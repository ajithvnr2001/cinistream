package com.example.viewmodel

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.data.AppDatabase
import com.example.data.ContinueWatchingHelper
import com.example.data.MediaHistoryEntity
import com.example.data.MediaHistoryRepository
import com.example.data.SubtitlePrefsRepository
import com.example.model.AspectRatioMode
import com.example.model.CollectionMovie
import com.example.model.EditionSource
import com.example.model.EpisodeSortOrder
import com.example.model.ExternalAudioTrack
import com.example.model.ExternalSubtitle
import com.example.model.JsonPlaylistItem
import com.example.model.M3uEntry
import com.example.model.MediaContentType
import com.example.model.ParsedYouTubeUrl
import com.example.model.SampleStream
import com.example.model.SampleStreamsCatalog
import com.example.model.SeriesEpisode
import com.example.model.StreamFormat
import com.example.model.SubtitleAppearance
import com.example.model.SubtitleBgPreset
import com.example.model.SubtitleColorPreset
import com.example.model.SubtitleHorizontalAlign
import com.example.model.SubtitlePositionPreset
import com.example.model.SubtitleTextSize
import com.example.model.TrackOption
import com.example.BuildConfig
import com.example.player.AudioDelayMath
import com.example.player.AutoSyncSnapshot
import com.example.player.CdnMirrorResolver
import com.example.player.CinePlayerManager
import com.example.player.DownloadRuntimeMeta
import com.example.player.DynamicSocksProxyManager
import com.example.player.ExternalAudioUrlInspector
import com.example.player.PlaylistAudioResolver
import com.example.player.ImdbMetadataClient
import com.example.player.JsonPlaylistLoadResult
import com.example.player.JsonPlaylistParser
import com.example.player.M3uInspectionResult
import com.example.player.M3uPlaylistParser
import com.example.player.MediaEdgeCache
import com.example.player.MediaFormatDetector
import com.example.player.MediaPlaybackService
import com.example.player.NetworkTransportMode
import com.example.player.NordLynxTunnelController
import com.example.player.NordVpnApiClient
import com.example.player.NordVpnCatalog
import com.example.player.NordVpnLocation
import com.example.player.NordVpnLocationCatalog
import com.example.player.NordVpnLoginResult
import com.example.player.NordVpnServer
import com.example.player.PlaybackProgressState
import com.example.player.PlayerNetworkStats
import com.example.player.PlayerPlaybackState
import com.example.player.PrivateDnsMode
import com.example.player.SmartVpnFailoverCoordinator
import com.example.player.StreamingNetworkEngine
import com.example.player.SubtitleHelper
import com.example.player.SystemVpnMonitor
import com.example.player.HdrToneMappingMode
import com.example.player.VideoDecoderMode
import com.example.data.DeviceSyncCodec
import com.example.data.DeviceSyncSnapshot
import com.example.data.FavoriteItemEntity
import com.example.data.FavoriteRepository
import com.example.data.GlobalSearchEngine
import com.example.data.NetworkServerEntity
import com.example.data.OfflineDownloadEntity
import com.example.model.AbLoopState
import com.example.model.ChapterMarker
import com.example.model.ChannelEpgNowNext
import com.example.model.GlobalSearchResult
import com.example.model.SleepTimerMode
import com.example.model.SleepTimerUiState
import com.example.model.UpNextCountdownState
import com.example.player.CredentialVault
import com.example.player.DownloadExternalAudioCandidate
import com.example.player.DownloadQualityOption
import com.example.player.LocalNetworkClient
import com.example.player.NetworkBrowserItem
import com.example.player.OfflineDownloadManager
import com.example.player.S3Client
import com.example.player.SecondarySubtitleEngine
import com.example.player.SecondarySubtitleTrack
import com.example.player.XmltvEpgParser
import com.example.player.YouTubeFetchResult
import com.example.player.YouTubeMetadataClient
import com.example.player.YouTubePlaybackQueueEngine
import com.example.player.YouTubeUrlParser
import com.example.remote.LocalWebRemoteServer
import com.example.remote.RemotePushAction
import com.example.remote.RemotePushCommand
import kotlinx.coroutines.Dispatchers
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.abs

data class ActiveMediaSession(
    val title: String,
    val sourceUri: String,
    val format: StreamFormat,
    val isLocalFile: Boolean = false,
    val externalSubtitles: List<ExternalSubtitle> = emptyList(),
    val externalAudios: List<ExternalAudioTrack> = emptyList(),
    val subtitleOffsetMs: Long = 0L,
    val mirrors: List<String> = emptyList(),
    val headers: Map<String, String> = emptyMap(),
    val seriesItemId: String? = null,
    val seriesTitle: String? = null,
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
    val episodeId: String? = null,
    val episodeCodeLabel: String? = null,
    val posterUrl: String? = null,
    val playlistId: String? = null,
    val youtubeVideoId: String? = null,
    val isYouTubeMusic: Boolean = false,
    val channelOrArtist: String? = null,
    val startPositionMs: Long = 0L,
    val sessionGeneration: Long = 0L
) {
    val isYouTube: Boolean
        get() = !youtubeVideoId.isNullOrBlank() || format.isYouTubeFormat

    val visibleEpisodeBadge: String?
        get() = episodeCodeLabel?.takeUnless { code ->
            title.contains(" · $code — ") || title.contains(" · S$seasonNumber E$episodeNumber — ")
        }
}

data class CineStreamUiState(
    val urlInput: String = "",
    val selectedFormat: StreamFormat = StreamFormat.AUTO,
    val detectedFormat: StreamFormat = StreamFormat.AUTO,
    val stagedSubtitle: ExternalSubtitle? = null,
    val inputError: String? = null,
    val isParsingPlaylist: Boolean = false,
    val isLoadingExternalAudio: Boolean = false,
    val externalAudioError: String? = null,
    val m3uEntries: List<M3uEntry> = emptyList(),
    val activeM3uEntryId: String? = null,
    val activeSession: ActiveMediaSession? = null,
    val pendingYouTubeImportChoice: ParsedYouTubeUrl? = null,
    val toastMessage: String? = null
)

sealed class CineNavigationEvent {
    data object OpenPlayer : CineNavigationEvent()
    data object OpenM3uSheet : CineNavigationEvent()
    data object OpenJsonSheet : CineNavigationEvent()
}

data class DownloadQualityPickerState(
    val isOpen: Boolean = false,
    val isLoading: Boolean = false,
    val title: String = "",
    val sourceUrl: String = "",
    val format: StreamFormat = StreamFormat.AUTO,
    val posterUrl: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val mirrorUrls: List<String> = emptyList(),
    val options: List<DownloadQualityOption> = emptyList()
)

class CineStreamViewModel(application: Application) : AndroidViewModel(application) {

    private val database = AppDatabase.getInstance(application)
    private val historyRepo = MediaHistoryRepository(database.mediaHistoryDao())
    private val favoriteRepo = FavoriteRepository(database.favoriteDao())
    private val offlineDownloadDao = database.offlineDownloadDao()
    private val networkServerDao = database.networkServerDao()
    private val prefsRepo = SubtitlePrefsRepository(application)

    val playerManager = CinePlayerManager(application)
    private val subtitleHelper = SubtitleHelper(application, playerManager.okHttpClient)
    private val m3uParser = M3uPlaylistParser(application, playerManager.okHttpClient)
    private val jsonParser = JsonPlaylistParser(application, playerManager.okHttpClient)
    private val imdbClient = ImdbMetadataClient(playerManager.okHttpClient)
    @Volatile
    private var runtimeYouTubeApiKey: String = ""
    private val _hasYouTubeApiKey = MutableStateFlow(
        YouTubeMetadataClient.isUsableApiKey(YouTubeMetadataClient.resolveConfiguredApiKey())
    )
    val hasYouTubeApiKey: StateFlow<Boolean> = _hasYouTubeApiKey.asStateFlow()
    private val youtubeClient = YouTubeMetadataClient(
        okHttpClient = playerManager.okHttpClient,
        apiKeyProvider = {
            runtimeYouTubeApiKey.takeIf { YouTubeMetadataClient.isUsableApiKey(it) }
                ?: YouTubeMetadataClient.resolveConfiguredApiKey()
        }
    )
    private val youtubeCompletionGuard = YouTubePlaybackQueueEngine.CompletionGuard()
    private val failedYouTubeEpisodeIds = mutableSetOf<String>()
    private var youtubeSessionGeneration: Long = 0L
    private val _youtubePlaybackState = MutableStateFlow(PlayerPlaybackState())
    val youtubePlaybackState: StateFlow<PlayerPlaybackState> = _youtubePlaybackState.asStateFlow()
    private val _youtubeProgressState = MutableStateFlow(PlaybackProgressState())
    val youtubeProgressState: StateFlow<PlaybackProgressState> = _youtubeProgressState.asStateFlow()
    private val nordVpnClient = NordVpnApiClient()
    private val nordLynxController = NordLynxTunnelController(application)
    private val smartVpnFailover = SmartVpnFailoverCoordinator()
    private val offlineDownloadManager = OfflineDownloadManager(application, offlineDownloadDao, playerManager.okHttpClient)
    private val localNetworkClient = LocalNetworkClient(playerManager.okHttpClient)
    private val xmltvEpgParser = XmltvEpgParser(playerManager.okHttpClient)
    private val webRemoteServer = LocalWebRemoteServer(
        onCommandReceived = { cmd -> handleRemotePushCommand(cmd) },
        onExportSyncJson = { exportDeviceSyncSnapshotJsonBlocking() }
    )
    private var activeNordUsername: String = ""
    private var activeNordPassword: String = ""
    private var activeNordLynxKey: String = ""
    private var pendingNordLynxLocation: NordVpnLocation? = null
    private var pendingNordLynxDnsMode: PrivateDnsMode? = null

    private val _vpnConsentEvents = MutableSharedFlow<Intent>(extraBufferCapacity = 1)
    val vpnConsentEvents: SharedFlow<Intent> = _vpnConsentEvents.asSharedFlow()

    private val _uiState = MutableStateFlow(CineStreamUiState())
    val uiState: StateFlow<CineStreamUiState> = _uiState.asStateFlow()

    private val _jsonPlaylistState = MutableStateFlow(JsonPlaylistUiState())
    val jsonPlaylistState: StateFlow<JsonPlaylistUiState> = _jsonPlaylistState.asStateFlow()

    private fun configuredBuildToken(): String {
        val raw = BuildConfig.NORDVPN_ACCESS_TOKEN.trim()
        return if (raw.isBlank() || raw.equals("YOUR_NORDVPN_ACCESS_TOKEN", ignoreCase = true)) {
            ""
        } else {
            raw
        }
    }

    private val _networkPrivacyState = MutableStateFlow(
        NetworkPrivacyUiState(
            hasConfiguredBuildToken = configuredBuildToken().isNotBlank()
        )
    )
    val networkPrivacyState: StateFlow<NetworkPrivacyUiState> = _networkPrivacyState.asStateFlow()

    private val _sampleStreams = MutableStateFlow(SampleStreamsCatalog.items)
    val sampleStreams: StateFlow<List<SampleStream>> = _sampleStreams.asStateFlow()

    val playbackState: StateFlow<PlayerPlaybackState> = playerManager.state
    val playbackProgressState: StateFlow<PlaybackProgressState> = playerManager.progressState
    val networkStats: StateFlow<PlayerNetworkStats> = playerManager.networkStats
    val autoSyncState: StateFlow<AutoSyncSnapshot> = playerManager.autoSyncState

    val history: StateFlow<List<MediaHistoryEntity>> = historyRepo.history.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val continueWatching: StateFlow<List<MediaHistoryEntity>> = history
        .map { ContinueWatchingHelper.buildContinueWatchingList(it) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    val episodeProgressMap: StateFlow<Map<String, Float>> = history
        .map { ContinueWatchingHelper.buildEpisodeProgressMap(it, scopeBySeries = true) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyMap()
        )

    val subtitleAppearance: StateFlow<SubtitleAppearance> = prefsRepo.appearance.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = SubtitleAppearance()
    )

    val aspectRatioMode: StateFlow<AspectRatioMode> = prefsRepo.aspectRatioMode.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = AspectRatioMode.FIT
    )

    val statsForNerdsEnabled: StateFlow<Boolean> = prefsRepo.statsForNerdsEnabled.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = false
    )

    val backgroundAudioEnabled: StateFlow<Boolean> = prefsRepo.backgroundAudioEnabled.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = false
    )

    val nightModeAudioEnabled: StateFlow<Boolean> = prefsRepo.nightModeAudioEnabled.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = false
    )

    val preferredAudioLanguage: StateFlow<String> = prefsRepo.preferredAudioLanguage.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = ""
    )

    val preferredSubtitleLanguage: StateFlow<String> = prefsRepo.preferredSubtitleLanguage.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = ""
    )

    val seekIntervalSeconds: StateFlow<Int> = prefsRepo.seekIntervalSeconds.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = 10
    )

    val autoPlayUpNextEnabled: StateFlow<Boolean> = prefsRepo.autoPlayUpNextEnabled.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = true
    )

    val autoSyncEnabled: StateFlow<Boolean> = prefsRepo.autoSyncEnabled.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = true
    )

    val favorites: StateFlow<List<FavoriteItemEntity>> = favoriteRepo.favorites.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val offlineDownloads: StateFlow<List<OfflineDownloadEntity>> = offlineDownloadManager.observeDownloads().stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val downloadSpeeds: StateFlow<Map<Long, Long>> = offlineDownloadManager.downloadSpeeds
    val downloadMeta: StateFlow<Map<Long, DownloadRuntimeMeta>> = offlineDownloadManager.downloadMeta

    val networkServers: StateFlow<List<NetworkServerEntity>> = networkServerDao.observeServers().stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    private val _globalSearchQuery = MutableStateFlow("")
    val globalSearchQuery: StateFlow<String> = _globalSearchQuery.asStateFlow()

    val globalSearchResults: StateFlow<List<GlobalSearchResult>> = combine(
        _globalSearchQuery,
        favorites,
        _jsonPlaylistState,
        _uiState,
        offlineDownloads,
        history
    ) { values ->
        val query = values[0] as String
        @Suppress("UNCHECKED_CAST")
        val favs = values[1] as List<FavoriteItemEntity>
        val jsonState = values[2] as JsonPlaylistUiState
        val ui = values[3] as CineStreamUiState
        @Suppress("UNCHECKED_CAST")
        val downloads = values[4] as List<OfflineDownloadEntity>
        @Suppress("UNCHECKED_CAST")
        val hist = values[5] as List<MediaHistoryEntity>
        GlobalSearchEngine.search(
            query = query,
            favorites = favs,
            jsonItems = jsonState.allItems,
            m3uEntries = ui.m3uEntries,
            downloads = downloads,
            history = hist
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    private val _sleepTimerState = MutableStateFlow(SleepTimerUiState())
    val sleepTimerState: StateFlow<SleepTimerUiState> = _sleepTimerState.asStateFlow()

    private val _upNextCountdown = MutableStateFlow<UpNextCountdownState?>(null)
    val upNextCountdown: StateFlow<UpNextCountdownState?> = _upNextCountdown.asStateFlow()

    private val _abLoopState = MutableStateFlow(AbLoopState())
    val abLoopState: StateFlow<AbLoopState> = _abLoopState.asStateFlow()

    private val _chapters = MutableStateFlow<List<ChapterMarker>>(emptyList())
    val chapters: StateFlow<List<ChapterMarker>> = _chapters.asStateFlow()

    private val _secondarySubtitleState = MutableStateFlow(SecondarySubtitleUiState())
    val secondarySubtitleState: StateFlow<SecondarySubtitleUiState> = _secondarySubtitleState.asStateFlow()

    private val _epgState = MutableStateFlow(EpgUiState())
    val epgState: StateFlow<EpgUiState> = _epgState.asStateFlow()

    private val _channelZapBanner = MutableStateFlow<ChannelZapBannerState?>(null)
    val channelZapBanner: StateFlow<ChannelZapBannerState?> = _channelZapBanner.asStateFlow()

    private val _localNetworkState = MutableStateFlow(LocalNetworkUiState())
    val localNetworkState: StateFlow<LocalNetworkUiState> = _localNetworkState.asStateFlow()

    private val _webRemoteState = MutableStateFlow(WebRemoteUiState())
    val webRemoteState: StateFlow<WebRemoteUiState> = _webRemoteState.asStateFlow()

    private val _downloadQualityPickerState = MutableStateFlow(DownloadQualityPickerState())
    val downloadQualityPickerState: StateFlow<DownloadQualityPickerState> = _downloadQualityPickerState.asStateFlow()

    private var qualityProbeJob: Job? = null

    // A cold ACTION_VIEW can finish before the NavHost starts collecting. A SharedFlow with
    // extra capacity still discards events in that window. Queue each action for one consumer.
    private val _navEvents = Channel<CineNavigationEvent>(Channel.BUFFERED)
    val navEvents = _navEvents.receiveAsFlow()

    private var progressPollingJob: Job? = null
    private var jsonEnrichJob: Job? = null
    private var volumePersistJob: Job? = null
    private var sleepTimerJob: Job? = null
    private var upNextCountdownJob: Job? = null
    private var channelZapBannerJob: Job? = null
    private var epgLoadJob: Job? = null
    private var dismissedUpNextEpisodeId: String? = null
    private var lastSavedProgressUri: String? = null
    private var lastSavedProgressMs: Long = -1L

    init {
        playerManager.onCdnFailover = { host, nodeIndex, totalNodes ->
            _uiState.update {
                it.copy(toastMessage = "CDN failover → $host ($nodeIndex/$totalNodes)")
            }
            if (statsForNerdsEnabled.value) {
                playerManager.syncNetworkStats()
            }
        }
        playerManager.onDecoderFallback = { failedCodec, switchedMode ->
            val failedLabel = failedCodec?.let { " ($it)" }.orEmpty()
            _uiState.update {
                it.copy(
                    toastMessage = "Decoder failed$failedLabel → Switched to ${switchedMode.label}"
                )
            }
            if (statsForNerdsEnabled.value) {
                playerManager.syncNetworkStats()
            }
        }
        playerManager.onTrackFallback = { trackLabel ->
            _uiState.update {
                it.copy(
                    toastMessage = "HEVC decode failed → Switched to compatible track ($trackLabel)"
                )
            }
            if (statsForNerdsEnabled.value) {
                playerManager.syncNetworkStats()
            }
        }
        playerManager.onTransportAutoFallback = { reason ->
            _uiState.update { it.copy(toastMessage = reason) }
            if (statsForNerdsEnabled.value) {
                playerManager.syncNetworkStats()
            }
        }
        viewModelScope.launch {
            prefsRepo.youtubeApiKey.collect { storedKey ->
                runtimeYouTubeApiKey = storedKey
                _hasYouTubeApiKey.value = YouTubeMetadataClient.isUsableApiKey(storedKey) ||
                    YouTubeMetadataClient.isUsableApiKey(YouTubeMetadataClient.resolveConfiguredApiKey())
            }
        }
        playerManager.onVideoFreezeRecovery = { _, message ->
            _uiState.update { it.copy(toastMessage = message) }
            if (statsForNerdsEnabled.value) {
                playerManager.syncNetworkStats()
            }
        }
        playerManager.onHdrToneMappingNotice = { message ->
            _uiState.update { it.copy(toastMessage = message) }
            if (statsForNerdsEnabled.value) {
                playerManager.syncNetworkStats()
            }
        }
        playerManager.onMediaEnded = {
            if (_sleepTimerState.value.mode == SleepTimerMode.END_OF_EPISODE) {
                cancelSleepTimer(silent = true)
                playerManager.pause()
                _uiState.update { it.copy(toastMessage = "Sleep timer paused playback at end of episode") }
            } else if (_upNextCountdown.value == null && autoPlayUpNextEnabled.value) {
                val started = maybeStartUpNextCountdown(forceImmediateOnEnd = true)
                if (!started) {
                    playNextEpisodeIfAvailable(autoTriggered = true)
                }
            }
        }
        playerManager.onSmartVpnStallCandidate = { estimatedBps ->
            handleSmartVpnStallCandidate(estimatedBps)
        }
        playerManager.onSmartVpnFatalNetworkError = { reason ->
            handleSmartVpnFatalNetworkError(reason)
        }
        playerManager.onEditionError = { reason -> _uiState.update { it.copy(toastMessage = reason) } }
        playerManager.onExternalAudioLoadFailed = { failedAudio, reason ->
            _uiState.update { state ->
                val updatedSession = state.activeSession?.let { s ->
                    s.copy(externalAudios = s.externalAudios.filterNot { it.id == failedAudio.id })
                }
                state.copy(
                    activeSession = updatedSession,
                    isLoadingExternalAudio = false,
                    externalAudioError = "Could not load \"${failedAudio.label}\": $reason",
                    toastMessage = "External audio failed (${failedAudio.label}) → Reverted to original audio"
                )
            }
        }
        MediaPlaybackService.onNotificationTogglePlayPause = {
            playerManager.togglePlayPause()
            syncBackgroundAudioNotification()
        }
        MediaPlaybackService.onNotificationStop = {
            pauseAndPersistProgress()
            setBackgroundAudioEnabled(false)
        }
        viewModelScope.launch {
            val savedVolume = prefsRepo.volumeBoostPercent.first()
            playerManager.setVolumePercent(savedVolume)
        }
        viewModelScope.launch {
            val savedNight = prefsRepo.nightModeAudioEnabled.first()
            playerManager.setNightModeAudio(savedNight)
        }
        viewModelScope.launch {
            val savedAutoSync = prefsRepo.autoSyncEnabled.first()
            playerManager.setAutoSyncEnabled(savedAutoSync)
        }
        viewModelScope.launch {
            val audioLang = prefsRepo.preferredAudioLanguage.first()
            val subLang = prefsRepo.preferredSubtitleLanguage.first()
            if (audioLang.isNotBlank() || subLang.isNotBlank()) {
                playerManager.applyPreferredLanguages(audioLang, subLang)
            }
        }
        viewModelScope.launch {
            val savedEpgUrl = prefsRepo.epgUrl.first()
            if (savedEpgUrl.isNotBlank()) {
                _epgState.update { it.copy(epgUrl = savedEpgUrl) }
            }
        }
        viewModelScope.launch {
            val savedDecoderMode = prefsRepo.videoDecoderMode.first()
            playerManager.setPreferredDecoderMode(savedDecoderMode, reloadActiveStream = false)
        }
        viewModelScope.launch {
            val savedHdrMode = prefsRepo.hdrToneMappingMode.first()
            playerManager.setHdrToneMappingMode(savedHdrMode, reloadActiveStream = false)
        }
        viewModelScope.launch {
            val savedTransportMode = prefsRepo.networkTransportMode.first()
            playerManager.setPreferredTransportMode(savedTransportMode, reloadActiveStream = false)
        }
        viewModelScope.launch {
            val savedPrivacy = prefsRepo.networkPrivacyPrefs.first()
            activeNordUsername = savedPrivacy.nordVpnUsername
            activeNordPassword = savedPrivacy.nordVpnPassword
            activeNordLynxKey = savedPrivacy.nordLynxPrivateKey
            val savedLocation = savedPrivacy.selectedLocation

            // Apply saved Private DNS immediately; SOCKS5 stays off when NordLynx key is present
            val useSocksFallback = savedPrivacy.nordVpnEnabled &&
                activeNordLynxKey.isBlank() &&
                activeNordUsername.isNotBlank() &&
                activeNordPassword.isNotBlank()
            val socksConfig = if (useSocksFallback) {
                DynamicSocksProxyManager.ActiveConfig(
                    enabled = true,
                    host = savedPrivacy.nordVpnServerHost,
                    username = activeNordUsername,
                    password = activeNordPassword
                )
            } else {
                DynamicSocksProxyManager.ActiveConfig()
            }
            playerManager.applyNetworkPrivacyConfig(
                dnsMode = savedPrivacy.privateDnsMode,
                nordConfig = socksConfig,
                reloadActiveStream = false
            )
            val appCtx = getApplication<Application>()
            val sysVpn = SystemVpnMonitor.isSystemVpnActive(appCtx)
            _networkPrivacyState.update {
                it.copy(
                    privateDnsMode = savedPrivacy.privateDnsMode,
                    nordVpnLoggedIn = savedPrivacy.hasNordCredentials,
                    nordVpnEnabled = savedPrivacy.nordVpnEnabled && savedPrivacy.hasNordCredentials,
                    smartAutoVpnFailoverEnabled = savedPrivacy.smartAutoVpnFailoverEnabled && savedPrivacy.hasNordCredentials,
                    selectedLocation = savedLocation,
                    selectedNordServerHost = savedPrivacy.nordVpnServerHost,
                    selectedNordServerLabel = savedLocation.displayLabel,
                    systemVpnActive = sysVpn
                )
            }

            // Refresh all 118+ NordVPN countries & cities silently in background
            launch {
                val liveLocations = nordVpnClient.fetchAllLocations()
                if (liveLocations.isNotEmpty()) {
                    _networkPrivacyState.update { state ->
                        val resolvedLoc = NordVpnLocationCatalog.findByCountryAndCity(
                            countryId = state.selectedLocation.countryId,
                            cityId = state.selectedLocation.cityId,
                            available = liveLocations
                        )
                        state.copy(
                            allLocations = liveLocations,
                            selectedLocation = resolvedLoc,
                            selectedNordServerLabel = resolvedLoc.displayLabel
                        )
                    }
                }
            }

            // Auto-reconnect embedded NordLynx tunnel if VPN consent was previously granted
            if (savedPrivacy.nordVpnEnabled && activeNordLynxKey.isNotBlank() &&
                nordLynxController.prepareVpnPermissionIntent() == null
            ) {
                connectNordLynxInternal(
                    location = savedLocation,
                    dnsMode = savedPrivacy.privateDnsMode,
                    reloadActiveStream = false,
                    autoProbe = false
                )
            }
        }
        viewModelScope.launch {
            enrichSamplesWithImdb()
        }
        viewModelScope.launch {
            val savedJsonUrls = prefsRepo.loadJsonPlaylistUrls()
            if (savedJsonUrls.isNotEmpty()) {
                loadMultipleJsonPlaylistsInternal(
                    urls = savedJsonUrls,
                    silentOnError = true,
                    showSummaryToast = false
                )
            }
        }
        startProgressPolling()
    }

    fun onUrlInputChanged(value: String) {
        val detected = MediaFormatDetector.detectFormat(value)
        _uiState.update {
            it.copy(
                urlInput = value,
                detectedFormat = detected,
                inputError = null
            )
        }
    }

    fun onFormatSelected(format: StreamFormat) {
        _uiState.update { it.copy(selectedFormat = format, inputError = null) }
    }

    fun clearUrlInput() {
        _uiState.update {
            it.copy(
                urlInput = "",
                detectedFormat = StreamFormat.AUTO,
                inputError = null
            )
        }
    }

    fun stageLocalSubtitle(uri: Uri) {
        viewModelScope.launch {
            val sub = subtitleHelper.buildFromLocalUri(uri)
            _uiState.update {
                it.copy(
                    stagedSubtitle = sub,
                    toastMessage = "Subtitle ready: ${sub.label} (${sub.formatBadge})"
                )
            }
        }
    }

    fun stageRemoteSubtitle(url: String) {
        val trimmed = url.trim()
        if (!MediaFormatDetector.isValidMediaLink(trimmed)) {
            _uiState.update { it.copy(toastMessage = "Enter a valid http:// or https:// subtitle URL") }
            return
        }
        viewModelScope.launch {
            val sub = subtitleHelper.buildFromRemoteUrl(trimmed)
            _uiState.update {
                it.copy(
                    stagedSubtitle = sub,
                    toastMessage = "Subtitle ready: ${sub.label} (${sub.formatBadge})"
                )
            }
        }
    }

    fun clearStagedSubtitle() {
        _uiState.update { it.copy(stagedSubtitle = null) }
    }

    fun launchFromUrlInput() {
        val raw = _uiState.value.urlInput.trim()
        if (raw.isBlank()) {
            _uiState.update { it.copy(inputError = "Please enter a valid video or stream URL.") }
            return
        }
        if (!MediaFormatDetector.isValidMediaLink(raw)) {
            _uiState.update { it.copy(inputError = "Link must start with http://, https://, or content://") }
            return
        }

        val chosenFormat = _uiState.value.selectedFormat
        val effectiveFormat = if (chosenFormat == StreamFormat.AUTO) {
            MediaFormatDetector.detectFormat(raw)
        } else {
            chosenFormat
        }
        val subtitle = _uiState.value.stagedSubtitle

        viewModelScope.launch {
            val parsedYouTube = YouTubeUrlParser.parse(raw)
            if (parsedYouTube != null) {
                when {
                    parsedYouTube.isCombinedVideoAndPlaylist -> {
                        _uiState.update {
                            it.copy(
                                inputError = null,
                                pendingYouTubeImportChoice = parsedYouTube
                            )
                        }
                    }
                    parsedYouTube.isPlaylistOnly -> {
                        importYouTubePlaylistUrl(parsedYouTube)
                    }
                    else -> {
                        playParsedYouTubeVideo(parsedYouTube)
                    }
                }
                return@launch
            }
            if (chosenFormat == StreamFormat.AUTO && MediaFormatDetector.shouldInspectAsJson(raw)) {
                loadJsonPlaylistFromUrl(raw, openSheetOnSuccess = true, silentOnError = false)
                return@launch
            }
            if (MediaFormatDetector.shouldInspectAsM3u(raw, chosenFormat)) {
                _uiState.update { it.copy(isParsingPlaylist = true) }
                val inspection = m3uParser.inspect(raw, isLocalFile = false)
                _uiState.update { it.copy(isParsingPlaylist = false) }
                when (inspection) {
                    is M3uInspectionResult.ChannelPlaylist -> {
                        _uiState.update {
                            it.copy(
                                m3uEntries = inspection.entries,
                                toastMessage = "Loaded ${inspection.entries.size} streams from M3U playlist"
                            )
                        }
                        val autoEpg = inspection.epgUrl ?: _epgState.value.epgUrl.takeIf { it.isNotBlank() }
                        if (!autoEpg.isNullOrBlank()) {
                            loadEpgFromUrl(autoEpg, silent = true)
                        }
                        if (inspection.entries.size == 1) {
                            playM3uEntry(inspection.entries.first())
                        } else {
                            _navEvents.send(CineNavigationEvent.OpenM3uSheet)
                        }
                        return@launch
                    }
                    M3uInspectionResult.DirectHlsStream -> {
                        startPlayback(
                            title = MediaFormatDetector.inferTitle(raw),
                            sourceUri = raw,
                            format = StreamFormat.HLS,
                            isLocalFile = false,
                            initialSubtitles = listOfNotNull(subtitle)
                        )
                        return@launch
                    }
                    M3uInspectionResult.FallbackDirectPlay -> {
                        // Fall through to standard playback
                    }
                }
            }

            startPlayback(
                title = MediaFormatDetector.inferTitle(raw),
                sourceUri = raw,
                format = effectiveFormat,
                isLocalFile = raw.startsWith("content://") || raw.startsWith("file://"),
                initialSubtitles = listOfNotNull(subtitle)
            )
        }
    }

    fun openLocalVideo(uri: Uri) {
        viewModelScope.launch {
            subtitleHelper.takePersistableReadPermission(uri)
            val displayName = subtitleHelper.resolveDisplayName(uri)
            val detected = MediaFormatDetector.detectFormat(uri.toString(), displayName)
            val title = MediaFormatDetector.inferTitle(uri.toString(), displayName)

            if (detected == StreamFormat.M3U) {
                openLocalM3uPlaylist(uri)
                return@launch
            }

            startPlayback(
                title = title,
                sourceUri = uri.toString(),
                format = detected,
                isLocalFile = true,
                initialSubtitles = listOfNotNull(_uiState.value.stagedSubtitle)
            )
        }
    }

    fun openLocalM3uPlaylist(uri: Uri) {
        viewModelScope.launch {
            subtitleHelper.takePersistableReadPermission(uri)
            _uiState.update { it.copy(isParsingPlaylist = true) }
            val result = m3uParser.inspect(uri.toString(), isLocalFile = true)
            _uiState.update { it.copy(isParsingPlaylist = false) }
            when (result) {
                is M3uInspectionResult.ChannelPlaylist -> {
                    _uiState.update {
                        it.copy(
                            m3uEntries = result.entries,
                            toastMessage = "Loaded ${result.entries.size} entries from M3U"
                        )
                    }
                    val autoEpg = result.epgUrl ?: _epgState.value.epgUrl.takeIf { it.isNotBlank() }
                    if (!autoEpg.isNullOrBlank()) {
                        loadEpgFromUrl(autoEpg, silent = true)
                    }
                    _navEvents.send(CineNavigationEvent.OpenM3uSheet)
                }
                M3uInspectionResult.DirectHlsStream,
                M3uInspectionResult.FallbackDirectPlay -> {
                    val displayName = subtitleHelper.resolveDisplayName(uri)
                    startPlayback(
                        title = MediaFormatDetector.inferTitle(uri.toString(), displayName),
                        sourceUri = uri.toString(),
                        format = StreamFormat.HLS,
                        isLocalFile = true,
                        initialSubtitles = listOfNotNull(_uiState.value.stagedSubtitle)
                    )
                }
            }
        }
    }

    fun playM3uEntry(entry: M3uEntry) {
        viewModelScope.launch {
            _uiState.update { it.copy(activeM3uEntryId = entry.id) }
            startPlayback(
                title = entry.title,
                sourceUri = entry.url,
                format = entry.format,
                isLocalFile = false,
                initialSubtitles = listOfNotNull(_uiState.value.stagedSubtitle)
            )
        }
    }

    fun playSampleStream(sample: SampleStream) {
        viewModelScope.launch {
            val subs = mutableListOf<ExternalSubtitle>()
            _uiState.value.stagedSubtitle?.let { subs.add(it) }
            if (subs.isEmpty() && !sample.sampleSubtitleUrl.isNullOrBlank()) {
                subs.add(subtitleHelper.buildFromRemoteUrl(sample.sampleSubtitleUrl))
            }
            startPlayback(
                title = sample.title,
                sourceUri = sample.url,
                format = sample.format,
                isLocalFile = sample.url.startsWith("file://"),
                initialSubtitles = subs,
                posterUrl = sample.posterUrl
            )
        }
    }

    // ==================== JSON PLAYLIST & IMDB INTEGRATION ====================

    private fun loadedPlaylistMessage(count: Int, label: String): String =
        getApplication<Application>().resources.getQuantityString(R.plurals.playlist_items_loaded, count, count, label)

    fun loadJsonPlaylistFromUrl(
        url: String,
        openSheetOnSuccess: Boolean = true,
        silentOnError: Boolean = false,
        selectLoadedPlaylist: Boolean = true
    ) {
        val trimmed = url.trim()
        val parsedYouTube = YouTubeUrlParser.parse(trimmed)
        if (parsedYouTube != null) {
            if (parsedYouTube.hasPlaylist) {
                viewModelScope.launch {
                    importYouTubePlaylistUrl(parsedYouTube)
                }
            } else {
                viewModelScope.launch {
                    playParsedYouTubeVideo(parsedYouTube)
                }
            }
            return
        }
        if (!trimmed.startsWith("http://", ignoreCase = true) &&
            !trimmed.startsWith("https://", ignoreCase = true)
        ) {
            _uiState.update { it.copy(toastMessage = "Enter a valid http:// or https:// JSON or YouTube playlist URL") }
            return
        }

        viewModelScope.launch {
            _jsonPlaylistState.update {
                it.copy(isLoading = true, errorMessage = null)
            }
            when (val result = jsonParser.loadFromUrl(trimmed)) {
                is JsonPlaylistLoadResult.Success -> {
                    val playlistId = MultiJsonPlaylistReducer.stablePlaylistId(trimmed, isLocal = false)
                    val label = result.sourceTitle?.takeIf { it.isNotBlank() }
                        ?: MediaFormatDetector.inferTitle(trimmed)
                    val loaded = LoadedJsonPlaylist(
                        id = playlistId,
                        label = label,
                        sourceUrl = trimmed,
                        isLocal = false,
                        items = result.items
                    )
                    var updatedState = _jsonPlaylistState.value
                    _jsonPlaylistState.update { current ->
                        MultiJsonPlaylistReducer.upsertPlaylist(
                            state = current,
                            playlist = loaded,
                            selectPlaylist = selectLoadedPlaylist
                        ).also { updatedState = it }
                    }
                    // Preserve any already-saved remote URLs that might have failed to boot earlier
                    val mergedRemoteUrls = SubtitlePrefsRepository.normalizeUrlList(
                        prefsRepo.loadJsonPlaylistUrls() + updatedState.remotePlaylistUrls + trimmed
                    )
                    prefsRepo.saveJsonPlaylistUrls(mergedRemoteUrls)

                    if (!silentOnError) {
                        val playlistCountSuffix = if (updatedState.playlists.size > 1) {
                            " (${updatedState.playlists.size} playlists active)"
                        } else {
                            ""
                        }
                        _uiState.update {
                            it.copy(
                                toastMessage = loadedPlaylistMessage(result.items.size, label) + playlistCountSuffix
                            )
                        }
                    }
                    if (openSheetOnSuccess) {
                        _navEvents.send(CineNavigationEvent.OpenJsonSheet)
                    }
                    prewarmFirstItemOrigin(updatedState.items.ifEmpty { updatedState.allItems })
                    startJsonImdbEnrichment(updatedState.allItems)
                    hydratePendingYouTubePlaylists(updatedState.allItems)
                }
                is JsonPlaylistLoadResult.Error -> {
                    _jsonPlaylistState.update {
                        it.copy(isLoading = false, errorMessage = if (silentOnError) null else result.message)
                    }
                    if (!silentOnError) {
                        _uiState.update { it.copy(toastMessage = result.message) }
                    }
                }
            }
        }
    }

    private suspend fun loadMultipleJsonPlaylistsInternal(
        urls: List<String>,
        silentOnError: Boolean,
        showSummaryToast: Boolean
    ) {
        val cleanedUrls = SubtitlePrefsRepository.normalizeUrlList(urls).filter {
            it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
        }
        if (cleanedUrls.isEmpty()) return

        _jsonPlaylistState.update { it.copy(isLoading = true, errorMessage = null) }
        val semaphore = Semaphore(3)
        val fetched = coroutineScope {
            cleanedUrls.map { url ->
                async {
                    semaphore.withPermit {
                        url to jsonParser.loadFromUrl(url)
                    }
                }
            }.awaitAll()
        }

        var successCount = 0
        var firstError: String? = null
        var latestState = _jsonPlaylistState.value
        for ((url, result) in fetched) {
            when (result) {
                is JsonPlaylistLoadResult.Success -> {
                    successCount++
                    val playlistId = MultiJsonPlaylistReducer.stablePlaylistId(url, isLocal = false)
                    val label = result.sourceTitle?.takeIf { it.isNotBlank() }
                        ?: MediaFormatDetector.inferTitle(url)
                    val loaded = LoadedJsonPlaylist(
                        id = playlistId,
                        label = label,
                        sourceUrl = url,
                        isLocal = false,
                        items = result.items
                    )
                    _jsonPlaylistState.update { current ->
                        MultiJsonPlaylistReducer.upsertPlaylist(
                            state = current,
                            playlist = loaded,
                            selectPlaylist = false
                        ).also { latestState = it }
                    }
                }
                is JsonPlaylistLoadResult.Error -> {
                    if (firstError == null) firstError = result.message
                }
            }
        }

        _jsonPlaylistState.update {
            it.copy(
                isLoading = false,
                errorMessage = if (successCount == 0 && !silentOnError) firstError else null
            )
        }

        if (successCount > 0) {
            if (showSummaryToast) {
                val totalItems = latestState.allItems.size
                val titles = getApplication<Application>().resources.getQuantityString(R.plurals.catalog_titles, totalItems, totalItems)
                val failedSuffix = if (successCount < cleanedUrls.size) {
                    " (${cleanedUrls.size - successCount} unreachable)"
                } else {
                    ""
                }
                _uiState.update {
                    it.copy(
                        toastMessage = "Refreshed $successCount JSON playlist${if (successCount == 1) "" else "s"} · $titles$failedSuffix"
                    )
                }
            }
            prewarmFirstItemOrigin(latestState.allItems)
            startJsonImdbEnrichment(latestState.allItems)
            hydratePendingYouTubePlaylists(latestState.allItems)
        } else if (!silentOnError && !firstError.isNullOrBlank()) {
            _uiState.update { it.copy(toastMessage = firstError) }
        }
    }

    fun loadJsonPlaylistFromUri(uri: Uri) {
        viewModelScope.launch {
            subtitleHelper.takePersistableReadPermission(uri)
            val displayName = subtitleHelper.resolveDisplayName(uri)
            val uriStr = uri.toString()
            _jsonPlaylistState.update { it.copy(isLoading = true, errorMessage = null) }
            when (val result = jsonParser.loadFromLocalUri(uri)) {
                is JsonPlaylistLoadResult.Success -> {
                    val playlistId = MultiJsonPlaylistReducer.stablePlaylistId(uriStr, isLocal = true)
                    val label = result.sourceTitle?.takeIf { it.isNotBlank() } ?: displayName
                    val loaded = LoadedJsonPlaylist(
                        id = playlistId,
                        label = label,
                        sourceUrl = uriStr,
                        isLocal = true,
                        items = result.items
                    )
                    var updatedState = _jsonPlaylistState.value
                    _jsonPlaylistState.update { current ->
                        MultiJsonPlaylistReducer.upsertPlaylist(
                            state = current,
                            playlist = loaded,
                            selectPlaylist = true
                        ).also { updatedState = it }
                    }
                    val playlistCountSuffix = if (updatedState.playlists.size > 1) {
                        " (${updatedState.playlists.size} playlists active)"
                    } else {
                        ""
                    }
                    _uiState.update {
                        it.copy(toastMessage = loadedPlaylistMessage(result.items.size, label) + playlistCountSuffix)
                    }
                    _navEvents.send(CineNavigationEvent.OpenJsonSheet)
                    prewarmFirstItemOrigin(updatedState.items.ifEmpty { updatedState.allItems })
                    startJsonImdbEnrichment(updatedState.allItems)
                    hydratePendingYouTubePlaylists(updatedState.allItems)
                }
                is JsonPlaylistLoadResult.Error -> {
                    _jsonPlaylistState.update { it.copy(isLoading = false, errorMessage = result.message) }
                    _uiState.update { it.copy(toastMessage = result.message) }
                }
            }
        }
    }

    fun selectJsonPlaylist(playlistId: String?) {
        _jsonPlaylistState.update { current ->
            MultiJsonPlaylistReducer.selectPlaylist(current, playlistId)
        }
    }

    fun removeJsonPlaylist(playlistId: String) {
        val target = _jsonPlaylistState.value.playlists.firstOrNull { it.id == playlistId } ?: return
        var updatedState = _jsonPlaylistState.value
        _jsonPlaylistState.update { current ->
            MultiJsonPlaylistReducer.removePlaylist(current, playlistId).also { updatedState = it }
        }
        viewModelScope.launch {
            if (target.isRemoteHttp) {
                val persisted = prefsRepo.loadJsonPlaylistUrls()
                    .filterNot { it.equals(target.sourceUrl, ignoreCase = true) }
                prefsRepo.saveJsonPlaylistUrls(persisted)
            }
            if (updatedState.playlists.isEmpty()) {
                jsonEnrichJob?.cancel()
            }
        }
        _uiState.update { it.copy(toastMessage = "Removed playlist: ${target.label}") }
    }

    fun refreshJsonPlaylist() {
        val state = _jsonPlaylistState.value
        val selectedId = state.selectedPlaylistId
        if (selectedId != null) {
            val selected = state.playlists.firstOrNull { it.id == selectedId }
            if (selected != null && selected.isRemoteHttp) {
                loadJsonPlaylistFromUrl(
                    url = selected.sourceUrl,
                    openSheetOnSuccess = false,
                    silentOnError = false,
                    selectLoadedPlaylist = true
                )
                return
            }
        }
        val remoteUrls = state.remotePlaylistUrls
        if (remoteUrls.isNotEmpty()) {
            viewModelScope.launch {
                loadMultipleJsonPlaylistsInternal(
                    urls = remoteUrls,
                    silentOnError = false,
                    showSummaryToast = true
                )
            }
            return
        }
        val legacyUrl = state.sourceUrl ?: return
        if (legacyUrl.startsWith("http://", ignoreCase = true) ||
            legacyUrl.startsWith("https://", ignoreCase = true)
        ) {
            loadJsonPlaylistFromUrl(
                url = legacyUrl,
                openSheetOnSuccess = false,
                silentOnError = false,
                selectLoadedPlaylist = true
            )
        }
    }

    fun clearJsonPlaylist() {
        jsonEnrichJob?.cancel()
        viewModelScope.launch { prefsRepo.saveJsonPlaylistUrls(emptyList()) }
        _jsonPlaylistState.value = JsonPlaylistUiState()
    }

    fun playJsonPlaylistItem(item: JsonPlaylistItem) {
        if (item.isCollection) {
            _jsonPlaylistState.update {
                it.copy(
                    selectedSeriesForSheet = null,
                    selectedCollectionForSheet = item
                )
            }
            val firstMovie = item.orderedCollectionMovies().firstOrNull()
            if (firstMovie != null) {
                StreamingNetworkEngine.prewarmMediaManifest(
                    mediaUrl = firstMovie.url,
                    okHttpClient = playerManager.okHttpClient,
                    headers = firstMovie.headers
                )
            }
            // Trigger lazy per-movie IMDb lookup if any film inside this collection is still missing metadata
            if (item.collectionMovies.any {
                    it.imageUrl.isNullOrBlank() || it.imdbRating.isNullOrBlank() || it.imdbId.isNullOrBlank()
                } && !_jsonPlaylistState.value.isEnrichingImdb
            ) {
                startJsonImdbEnrichment(listOf(item))
            }
            return
        }
        if (item.isSeries) {
            _jsonPlaylistState.update {
                it.copy(
                    selectedSeriesForSheet = item,
                    selectedCollectionForSheet = null
                )
            }
            if (item.isYouTubePlaylist && !item.isRemotePlaylistLoading) {
                val plId = item.youtubePlaylistId
                val needsInitialOrStaleSync = item.totalEpisodes == 0 ||
                    (plId != null && !youtubeClient.isPlaylistCacheFresh(plId, item.isYouTubeMusic))
                if (needsInitialOrStaleSync) {
                    hydrateYouTubePlaylistItem(item, forceRefresh = false)
                }
            } else if (!item.isYouTube) {
                val firstEp = item.seasons.firstOrNull()?.episodes?.firstOrNull()
                if (firstEp != null) {
                    StreamingNetworkEngine.prewarmMediaManifest(
                        mediaUrl = firstEp.url,
                        okHttpClient = playerManager.okHttpClient,
                        headers = firstEp.headers
                    )
                }
            }
            return
        }
        viewModelScope.launch {
            _jsonPlaylistState.update {
                it.copy(
                    activeItemId = item.id,
                    activeEpisodeId = null,
                    selectedSeriesForSheet = null,
                    selectedCollectionForSheet = null
                )
            }
            val subs = mutableListOf<ExternalSubtitle>()
            _uiState.value.stagedSubtitle?.let { subs.add(it) }
            if (!item.subtitleUrl.isNullOrBlank()) {
                val remoteSub = subtitleHelper.buildFromRemoteUrl(item.subtitleUrl)
                subs.add(
                    if (!item.subtitleLabel.isNullOrBlank()) {
                        remoteSub.copy(label = item.subtitleLabel)
                    } else {
                        remoteSub
                    }
                )
            }
            val audioBundle = PlaylistAudioResolver.resolve(
                specs = item.externalAudios,
                okHttpClient = playerManager.okHttpClient,
                headers = item.headers
            )
            val effectiveFormat = if (item.format == StreamFormat.AUTO) {
                MediaFormatDetector.detectFormat(item.url)
            } else {
                item.format
            }
            startPlayback(
                title = item.title,
                sourceUri = item.url,
                format = effectiveFormat,
                isLocalFile = item.url.startsWith("content://") || item.url.startsWith("file://"),
                initialSubtitles = subs,
                initialExternalAudios = audioBundle.tracks,
                autoSelectAudioId = audioBundle.autoSelectAudioId,
                initialAudioDelayMs = audioBundle.initialDelayMs,
                mirrors = item.mirrors,
                headers = item.headers,
                posterUrl = item.imageUrl,
                playlistId = _jsonPlaylistState.value.selectedPlaylistId,
                youtubeVideoId = item.youtubeVideoId ?: YouTubeUrlParser.parse(item.url)?.videoId,
                isYouTubeMusic = item.isYouTubeMusic || effectiveFormat == StreamFormat.YOUTUBE_MUSIC,
                channelOrArtist = item.channelOrArtist
            )
        }
    }

    fun dismissSeriesSheet() {
        _jsonPlaylistState.update { it.copy(selectedSeriesForSheet = null) }
    }

    fun dismissCollectionSheet() {
        _jsonPlaylistState.update { it.copy(selectedCollectionForSheet = null) }
    }

    fun playCollectionMovie(collection: JsonPlaylistItem, movie: CollectionMovie) {
        viewModelScope.launch {
            _jsonPlaylistState.update {
                it.copy(
                    activeItemId = collection.id,
                    activeEpisodeId = movie.id,
                    selectedSeriesForSheet = null,
                    selectedCollectionForSheet = null
                )
            }
            val subs = mutableListOf<ExternalSubtitle>()
            _uiState.value.stagedSubtitle?.let { subs.add(it) }
            if (!movie.subtitleUrl.isNullOrBlank()) {
                val remoteSub = subtitleHelper.buildFromRemoteUrl(movie.subtitleUrl)
                subs.add(
                    if (!movie.subtitleLabel.isNullOrBlank()) {
                        remoteSub.copy(label = movie.subtitleLabel)
                    } else {
                        remoteSub
                    }
                )
            }
            val audioBundle = PlaylistAudioResolver.resolve(
                specs = movie.externalAudios,
                okHttpClient = playerManager.okHttpClient,
                headers = movie.headers
            )
            val effectiveFormat = if (movie.format == StreamFormat.AUTO) {
                MediaFormatDetector.detectFormat(movie.url)
            } else {
                movie.format
            }
            val displayTitle = if (!movie.releaseYear.isNullOrBlank() && !movie.title.contains(movie.releaseYear)) {
                "${movie.title} (${movie.releaseYear})"
            } else {
                movie.title
            }
            startPlayback(
                title = displayTitle,
                sourceUri = movie.url,
                format = effectiveFormat,
                isLocalFile = movie.url.startsWith("content://") || movie.url.startsWith("file://"),
                initialSubtitles = subs,
                initialExternalAudios = audioBundle.tracks,
                autoSelectAudioId = audioBundle.autoSelectAudioId,
                initialAudioDelayMs = audioBundle.initialDelayMs,
                mirrors = movie.mirrors,
                headers = movie.headers,
                seriesItemId = collection.id,
                seriesTitle = collection.title,
                seasonNumber = null,
                episodeNumber = movie.order,
                episodeId = movie.id,
                episodeCodeLabel = null,
                posterUrl = movie.imageUrl ?: collection.imageUrl,
                playlistId = _jsonPlaylistState.value.selectedPlaylistId
            )
            val nextMovie = collection.findNextCollectionMovie(movie.id)
            if (nextMovie != null) {
                StreamingNetworkEngine.prewarmMediaManifest(
                    mediaUrl = nextMovie.url,
                    okHttpClient = playerManager.okHttpClient,
                    headers = nextMovie.headers
                )
                nextMovie.externalAudios.firstOrNull()?.url?.let { extUrl ->
                    StreamingNetworkEngine.prewarmMediaManifest(
                        mediaUrl = extUrl,
                        okHttpClient = playerManager.okHttpClient,
                        headers = nextMovie.headers
                    )
                }
            }
        }
    }

    fun downloadCollectionMovie(collection: JsonPlaylistItem, movie: CollectionMovie) {
        val displayTitle = if (!movie.releaseYear.isNullOrBlank() && !movie.title.contains(movie.releaseYear)) {
            "${movie.title} (${movie.releaseYear})"
        } else {
            movie.title
        }
        viewModelScope.launch {
            val externalCandidates = if (movie.externalAudios.isNotEmpty()) {
                val bundle = PlaylistAudioResolver.resolve(
                    specs = movie.externalAudios,
                    okHttpClient = playerManager.okHttpClient,
                    headers = movie.headers
                )
                bundle.tracks.map { track ->
                    val matchingSpec = movie.externalAudios.firstOrNull {
                        it.url.trim().equals(track.url.trim(), ignoreCase = true)
                    }
                    DownloadExternalAudioCandidate(
                        id = track.id,
                        url = track.url,
                        label = track.label,
                        language = matchingSpec?.language,
                        formatBadge = track.formatBadge,
                        isHls = track.isHls,
                        delayMs = matchingSpec?.delayMs ?: 0L,
                        isCurrentlyActive = track.id == bundle.autoSelectAudioId
                    )
                }
            } else {
                emptyList()
            }
            startOfflineDownload(
                title = displayTitle,
                url = movie.url,
                format = movie.format,
                posterUrl = movie.imageUrl ?: collection.imageUrl,
                headers = movie.headers,
                externalAudios = externalCandidates,
                mirrorUrls = movie.mirrors
            )
        }
    }

    fun playSeriesEpisode(series: JsonPlaylistItem, episode: SeriesEpisode) {
        if (!episode.isAvailable) {
            _uiState.update {
                it.copy(toastMessage = episode.unavailableReason ?: "This video is unavailable on YouTube.")
            }
            return
        }
        viewModelScope.launch {
            if (_uiState.value.activeSession?.seriesItemId != series.id) {
                failedYouTubeEpisodeIds.clear()
            }
            failedYouTubeEpisodeIds.remove(episode.id)
            _jsonPlaylistState.update {
                it.copy(
                    activeItemId = series.id,
                    activeEpisodeId = episode.id,
                    selectedSeriesForSheet = null,
                    selectedCollectionForSheet = null
                )
            }
            val subs = mutableListOf<ExternalSubtitle>()
            _uiState.value.stagedSubtitle?.let { subs.add(it) }
            if (!episode.subtitleUrl.isNullOrBlank()) {
                val remoteSub = subtitleHelper.buildFromRemoteUrl(episode.subtitleUrl)
                subs.add(
                    if (!episode.subtitleLabel.isNullOrBlank()) {
                        remoteSub.copy(label = episode.subtitleLabel)
                    } else {
                        remoteSub
                    }
                )
            }
            val effectiveFormat = if (episode.format == StreamFormat.AUTO) {
                MediaFormatDetector.detectFormat(episode.url)
            } else {
                episode.format
            }
            val resolvedYtVideoId = episode.youtubeVideoId ?: YouTubeUrlParser.parse(episode.url)?.videoId
            val isYtEp = !resolvedYtVideoId.isNullOrBlank() || effectiveFormat.isYouTubeFormat
            val audioBundle = if (isYtEp) {
                null
            } else {
                PlaylistAudioResolver.resolve(
                    specs = episode.externalAudios,
                    okHttpClient = playerManager.okHttpClient,
                    headers = episode.headers
                )
            }
            startPlayback(
                title = episode.playbackTitle(series.title),
                sourceUri = episode.url,
                format = effectiveFormat,
                isLocalFile = episode.url.startsWith("content://") || episode.url.startsWith("file://"),
                initialSubtitles = subs,
                initialExternalAudios = audioBundle?.tracks.orEmpty(),
                autoSelectAudioId = audioBundle?.autoSelectAudioId,
                initialAudioDelayMs = audioBundle?.initialDelayMs,
                mirrors = episode.mirrors,
                headers = episode.headers,
                seriesItemId = series.id,
                seriesTitle = series.title,
                seasonNumber = episode.seasonNumber.takeUnless { isYtEp },
                episodeNumber = if (isYtEp) episode.titledEpisode else episode.episodeNumber,
                episodeId = episode.id,
                episodeCodeLabel = episode.codeLabel,
                posterUrl = episode.imageUrl ?: series.imageUrl,
                playlistId = _jsonPlaylistState.value.selectedPlaylistId,
                youtubeVideoId = resolvedYtVideoId,
                isYouTubeMusic = episode.isYouTubeMusic || series.isYouTubeMusic || effectiveFormat == StreamFormat.YOUTUBE_MUSIC,
                channelOrArtist = episode.channelOrArtist ?: series.channelOrArtist
            )
            if (!isYtEp) {
                val nextEp = series.findNextEpisode(episode.id, series.sortOrder, failedYouTubeEpisodeIds)
                if (nextEp != null && !nextEp.isYouTube) {
                    StreamingNetworkEngine.prewarmMediaManifest(
                        mediaUrl = nextEp.url,
                        okHttpClient = playerManager.okHttpClient,
                        headers = nextEp.headers
                    )
                    nextEp.externalAudios.firstOrNull()?.url?.let { extUrl ->
                        StreamingNetworkEngine.prewarmMediaManifest(
                            mediaUrl = extUrl,
                            okHttpClient = playerManager.okHttpClient,
                            headers = nextEp.headers
                        )
                    }
                }
            }
        }
    }

    private fun prewarmFirstItemOrigin(items: List<JsonPlaylistItem>) {
        val firstUrl = items.firstNotNullOfOrNull { item ->
            when {
                item.isCollection -> item.orderedCollectionMovies().firstOrNull()?.url
                item.isSeries -> item.seasons.firstOrNull()?.episodes?.firstOrNull()?.url
                else -> item.url.takeIf { it.isNotBlank() }
            }
        }
        StreamingNetworkEngine.prewarmOrigin(firstUrl, playerManager.okHttpClient)
    }

    fun playPreviousEpisode() {
        val session = _uiState.value.activeSession ?: return
        val seriesId = session.seriesItemId ?: return
        val container = _jsonPlaylistState.value.allItems.firstOrNull { it.id == seriesId } ?: return
        if (container.isCollection) {
            val prevMovie = container.findPreviousCollectionMovie(session.episodeId) ?: return
            _uiState.update { it.copy(toastMessage = "Playing ${prevMovie.title}") }
            playCollectionMovie(container, prevMovie)
            return
        }
        val prevEp = container.findPreviousEpisode(
            currentEpisodeId = session.episodeId,
            overrideSortOrder = container.sortOrder,
            skippedOrFailedIds = failedYouTubeEpisodeIds
        ) ?: return
        _uiState.update {
            it.copy(toastMessage = "Playing ${prevEp.codeLabel} — ${prevEp.title}")
        }
        playSeriesEpisode(container, prevEp)
    }

    fun playNextEpisode() {
        playNextEpisodeIfAvailable(autoTriggered = false)
    }

    private fun playNextEpisodeIfAvailable(autoTriggered: Boolean) {
        val session = _uiState.value.activeSession ?: return
        val seriesId = session.seriesItemId ?: return
        val container = _jsonPlaylistState.value.allItems.firstOrNull { it.id == seriesId } ?: return
        if (container.isCollection) {
            val nextMovie = container.findNextCollectionMovie(session.episodeId) ?: return
            _uiState.update {
                it.copy(
                    toastMessage = if (autoTriggered) {
                        "Up Next: ${nextMovie.title}"
                    } else {
                        "Playing ${nextMovie.title}"
                    }
                )
            }
            playCollectionMovie(container, nextMovie)
            return
        }
        val nextEp = container.findNextEpisode(
            currentEpisodeId = session.episodeId,
            overrideSortOrder = container.sortOrder,
            skippedOrFailedIds = failedYouTubeEpisodeIds
        ) ?: return
        _uiState.update {
            it.copy(
                toastMessage = if (autoTriggered) {
                    "Up Next: ${nextEp.codeLabel} — ${nextEp.title}"
                } else {
                    "Playing ${nextEp.codeLabel} — ${nextEp.title}"
                }
            )
        }
        playSeriesEpisode(container, nextEp)
    }

    // ==================== V1.52: YOUTUBE & YOUTUBE MUSIC SUPPORT ====================

    fun dismissPendingYouTubeImportChoice() {
        _uiState.update { it.copy(pendingYouTubeImportChoice = null) }
    }

    fun resolvePendingYouTubeImportChoice(importAsPlaylist: Boolean) {
        val pending = _uiState.value.pendingYouTubeImportChoice ?: return
        _uiState.update { it.copy(pendingYouTubeImportChoice = null) }
        viewModelScope.launch {
            if (importAsPlaylist && pending.hasPlaylist) {
                importYouTubePlaylistUrl(pending)
            } else {
                playParsedYouTubeVideo(pending)
            }
        }
    }

    private suspend fun playParsedYouTubeVideo(parsed: ParsedYouTubeUrl) {
        val videoId = parsed.videoId ?: return
        val canonicalUrl = YouTubeUrlParser.buildCanonicalWatchUrl(videoId, parsed.isYouTubeMusic)
        _uiState.update { it.copy(isParsingPlaylist = true, inputError = null) }
        val fetched = youtubeClient.fetchVideoMetadata(videoId, parsed.isYouTubeMusic)
        _uiState.update { it.copy(isParsingPlaylist = false) }
        val meta = (fetched as? YouTubeFetchResult.Success)?.data
        if (meta != null && !meta.isAvailable) {
            _uiState.update {
                it.copy(toastMessage = meta.unavailableReason ?: "This YouTube video is unavailable.")
            }
            return
        }
        startPlayback(
            title = meta?.title ?: MediaFormatDetector.inferTitle(canonicalUrl),
            sourceUri = canonicalUrl,
            format = parsed.streamFormat,
            isLocalFile = false,
            initialSubtitles = emptyList(),
            posterUrl = meta?.thumbnailUrl ?: YouTubeUrlParser.buildThumbnailUrl(videoId),
            youtubeVideoId = videoId,
            isYouTubeMusic = parsed.isYouTubeMusic,
            channelOrArtist = meta?.channelOrArtist
        )
    }

    private suspend fun importYouTubePlaylistUrl(parsed: ParsedYouTubeUrl) {
        val playlistId = parsed.playlistId ?: return
        val itemId = YouTubeMetadataClient.buildPlaylistItemId(playlistId, parsed.isYouTubeMusic)
        val existingItem = _jsonPlaylistState.value.allItems.firstOrNull {
            it.id == itemId || (it.youtubePlaylistId == playlistId && it.isYouTubeMusic == parsed.isYouTubeMusic)
        }
        if (existingItem != null && existingItem.totalEpisodes > 0) {
            _jsonPlaylistState.update {
                it.copy(
                    selectedSeriesForSheet = existingItem,
                    selectedCollectionForSheet = null
                )
            }
            _uiState.update {
                it.copy(toastMessage = "Opened existing playlist: ${existingItem.title}")
            }
            return
        }

        val placeholder = JsonPlaylistItem(
            id = itemId,
            title = if (parsed.isYouTubeMusic) "YouTube Music Playlist" else "YouTube Playlist",
            url = YouTubeUrlParser.buildCanonicalPlaylistUrl(playlistId, parsed.isYouTubeMusic),
            groupTitle = if (parsed.isYouTubeMusic) "YouTube Music" else "YouTube Playlists",
            format = parsed.streamFormat,
            contentType = MediaContentType.SERIES,
            youtubePlaylistId = playlistId,
            isYouTubeMusic = parsed.isYouTubeMusic,
            isRemotePlaylistLoading = true
        )
        upsertYouTubeCatalogItem(placeholder, openSeriesSheet = true)
        hydrateYouTubePlaylistItem(placeholder, forceRefresh = false)
    }

    private fun upsertYouTubeCatalogItem(item: JsonPlaylistItem, openSeriesSheet: Boolean) {
        val catalogId = "youtube_imported_catalog"
        _jsonPlaylistState.update { current ->
            val existingPlaylist = current.playlists.firstOrNull { it.id == catalogId }
            val mergedItems = if (existingPlaylist != null) {
                val filtered = existingPlaylist.items.filterNot {
                    it.id == item.id ||
                        (!it.youtubePlaylistId.isNullOrBlank() &&
                            it.youtubePlaylistId == item.youtubePlaylistId &&
                            it.isYouTubeMusic == item.isYouTubeMusic)
                }
                listOf(item) + filtered
            } else {
                listOf(item)
            }
            val loaded = LoadedJsonPlaylist(
                id = catalogId,
                label = "YouTube & Music",
                sourceUrl = "youtube://imported",
                isLocal = true,
                items = mergedItems
            )
            val updated = MultiJsonPlaylistReducer.upsertPlaylist(
                state = current,
                playlist = loaded,
                selectPlaylist = false
            )
            if (openSeriesSheet) {
                updated.copy(
                    selectedSeriesForSheet = item,
                    selectedCollectionForSheet = null
                )
            } else {
                updated
            }
        }
    }

    private fun hydratePendingYouTubePlaylists(items: List<JsonPlaylistItem>) {
        val pending = items.filter { it.isYouTubePlaylist && it.totalEpisodes == 0 && !it.isRemotePlaylistLoading }
        if (pending.isEmpty()) return
        viewModelScope.launch {
            for (item in pending) {
                hydrateYouTubePlaylistItem(item, forceRefresh = false)
            }
        }
    }

    fun refreshYouTubePlaylistItem(item: JsonPlaylistItem) {
        hydrateYouTubePlaylistItem(item, forceRefresh = true)
    }

    fun saveYouTubeApiKey(rawKey: String) {
        val clean = rawKey.trim()
        viewModelScope.launch {
            prefsRepo.updateYouTubeApiKey(clean)
            runtimeYouTubeApiKey = clean
            _hasYouTubeApiKey.value = YouTubeMetadataClient.isUsableApiKey(clean) ||
                YouTubeMetadataClient.isUsableApiKey(YouTubeMetadataClient.resolveConfiguredApiKey())
            youtubeClient.clearCache()
            val statusMsg = if (clean.isBlank()) {
                "YouTube API key cleared (using public RSS feed)"
            } else {
                "YouTube API key saved — refreshing playlists…"
            }
            _uiState.update { it.copy(toastMessage = statusMsg) }
            val activeSheetSeries = _jsonPlaylistState.value.selectedSeriesForSheet
            val allYtPlaylists = _jsonPlaylistState.value.allItems.filter { it.isYouTubePlaylist }
            val orderedTargets = buildList {
                if (activeSheetSeries != null && activeSheetSeries.isYouTubePlaylist) {
                    add(activeSheetSeries)
                }
                allYtPlaylists.forEach { pl ->
                    if (none { it.id == pl.id }) add(pl)
                }
            }
            orderedTargets.forEach { hydrateYouTubePlaylistItem(it, forceRefresh = true) }
        }
    }

    fun hydrateYouTubePlaylistItem(item: JsonPlaylistItem, forceRefresh: Boolean = false) {
        val playlistId = item.youtubePlaylistId ?: return
        updateSeriesItemEverywhere(item.id) {
            it.copy(isRemotePlaylistLoading = true, remotePlaylistError = null)
        }
        viewModelScope.launch {
            when (val result = youtubeClient.fetchPlaylist(
                playlistId = playlistId,
                isYouTubeMusic = item.isYouTubeMusic,
                preferredTitle = item.title,
                forceRefresh = forceRefresh
            )) {
                is YouTubeFetchResult.Success -> {
                    val latestExisting = _jsonPlaylistState.value.allItems.firstOrNull { it.id == item.id } ?: item
                    val merged = youtubeClient.mergeHydratedPlaylist(latestExisting, result.data)
                    updateSeriesItemEverywhere(item.id) { merged }
                    _uiState.update {
                        it.copy(
                            toastMessage = loadedPlaylistMessage(merged.totalEpisodes, merged.title)
                        )
                    }
                }
                is YouTubeFetchResult.Error -> {
                    updateSeriesItemEverywhere(item.id) {
                        it.copy(
                            isRemotePlaylistLoading = false,
                            remotePlaylistError = result.message
                        )
                    }
                    _uiState.update { it.copy(toastMessage = result.message) }
                }
            }
        }
    }

    fun setSeriesSortOrder(seriesId: String, sortOrder: EpisodeSortOrder) {
        updateSeriesItemEverywhere(seriesId) { it.copy(sortOrder = sortOrder) }
        _uiState.update {
            it.copy(toastMessage = "Sorted by ${sortOrder.label}")
        }
    }

    private fun updateSeriesItemEverywhere(
        seriesId: String,
        transform: (JsonPlaylistItem) -> JsonPlaylistItem
    ) {
        _jsonPlaylistState.update { current ->
            val updatedPlaylists = current.playlists.map { pl ->
                val hasMatch = pl.items.any { it.id == seriesId }
                if (hasMatch) {
                    pl.copy(items = pl.items.map { if (it.id == seriesId) transform(it) else it })
                } else {
                    pl
                }
            }
            val updatedItems = current.items.map { if (it.id == seriesId) transform(it) else it }
            val updatedSelectedSeries = current.selectedSeriesForSheet?.let { sel ->
                if (sel.id == seriesId) transform(sel) else sel
            }
            current.copy(
                playlists = updatedPlaylists,
                items = updatedItems,
                selectedSeriesForSheet = updatedSelectedSeries
            )
        }
    }

    fun onYouTubePlaybackUpdate(
        isPlaying: Boolean,
        isBuffering: Boolean,
        positionMs: Long,
        durationMs: Long
    ) {
        if (_uiState.value.activeSession?.isYouTube != true) return
        val currentState = _youtubePlaybackState.value
        // Periodic metadata and pause callbacks continue after an IFrame error.
        if (currentState.errorMessage != null && !isPlaying) return
        _youtubePlaybackState.value = currentState.copy(
            isPlaying = isPlaying,
            isBuffering = isBuffering,
            errorMessage = null
        )
        if (positionMs >= 0L || durationMs > 0L) {
            val prev = _youtubeProgressState.value
            val nextPos = if (positionMs >= 0L) positionMs else prev.currentPositionMs
            val nextDur = if (durationMs > 0L) durationMs else prev.durationMs
            _youtubeProgressState.value = prev.copy(
                currentPositionMs = nextPos,
                durationMs = nextDur,
                bufferedPositionMs = nextPos
            )
        }
    }

    fun onYouTubePlaybackEnded(videoId: String, generation: Long) {
        val session = _uiState.value.activeSession ?: return
        if (!session.isYouTube || session.youtubeVideoId != videoId || session.sessionGeneration != generation) return
        val dedupeKey = "${session.seriesItemId.orEmpty()}:${session.episodeId.orEmpty()}:$videoId"
        if (!youtubeCompletionGuard.tryConsume(dedupeKey, generation)) return

        persistCurrentPosition()
        val seriesId = session.seriesItemId
        if (seriesId.isNullOrBlank()) return
        val container = _jsonPlaylistState.value.allItems.firstOrNull { it.id == seriesId } ?: return
        val nextEp = container.findNextEpisode(
            currentEpisodeId = session.episodeId,
            overrideSortOrder = container.sortOrder,
            skippedOrFailedIds = failedYouTubeEpisodeIds
        )
        if (nextEp != null) {
            _uiState.update {
                it.copy(toastMessage = "Up Next: ${nextEp.codeLabel} — ${nextEp.title}")
            }
            playSeriesEpisode(container, nextEp)
        } else {
            _youtubePlaybackState.update { it.copy(isPlaying = false, isBuffering = false) }
            _uiState.update { it.copy(toastMessage = "Reached end of ${container.title}") }
        }
    }

    fun onYouTubePlaybackError(
        videoId: String,
        errorCode: Int,
        message: String,
        isUnplayableOrRestricted: Boolean
    ) {
        val session = _uiState.value.activeSession ?: return
        if (!session.isYouTube || session.youtubeVideoId != videoId) return
        val seriesId = session.seriesItemId
        val episodeId = session.episodeId
        // A device-wide embed restriction (e.g. 150) must not burn through the rest of
        // a 700-video playlist. Keep the requested video available for Retry / handoff.
        if (errorCode == 100 && isUnplayableOrRestricted && !seriesId.isNullOrBlank() && !episodeId.isNullOrBlank()) {
            failedYouTubeEpisodeIds.add(episodeId)
            val container = _jsonPlaylistState.value.allItems.firstOrNull { it.id == seriesId }
            val nextEp = container?.findNextEpisode(
                currentEpisodeId = episodeId,
                overrideSortOrder = container.sortOrder,
                skippedOrFailedIds = failedYouTubeEpisodeIds
            )
            if (container != null && nextEp != null) {
                _uiState.update {
                    it.copy(toastMessage = "Skipped unavailable video → ${nextEp.title}")
                }
                playSeriesEpisode(container, nextEp)
                return
            }
        }
        _youtubePlaybackState.update {
            it.copy(isPlaying = false, isBuffering = false, errorMessage = message)
        }
    }

    fun switchToNextCdnMirror() {
        val host = playerManager.switchToNextCdnMirror()
        if (host != null) {
            val st = playerManager.state.value
            _uiState.update {
                it.copy(toastMessage = "Switched CDN → $host (${st.activeCdnIndex}/${st.totalCdnNodes})")
            }
            if (statsForNerdsEnabled.value) {
                playerManager.syncNetworkStats()
            }
        } else {
            _uiState.update {
                it.copy(toastMessage = "No alternate CDN mirrors configured for this stream")
            }
        }
    }

    fun clearMediaEdgeCache() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                MediaEdgeCache.clearAll()
            }
            playerManager.syncNetworkStats()
            _uiState.update {
                it.copy(toastMessage = "Local edge disk cache cleared")
            }
        }
    }

    fun setVideoDecoderMode(mode: VideoDecoderMode) {
        playerManager.setPreferredDecoderMode(mode, reloadActiveStream = true)
        viewModelScope.launch {
            prefsRepo.updateVideoDecoderMode(mode)
        }
        _uiState.update {
            it.copy(toastMessage = "Decoder set to ${mode.label}")
        }
        if (statsForNerdsEnabled.value) {
            playerManager.syncNetworkStats()
        }
    }

    fun setHdrToneMappingMode(mode: HdrToneMappingMode) {
        playerManager.setHdrToneMappingMode(mode, reloadActiveStream = true)
        viewModelScope.launch {
            prefsRepo.updateHdrToneMappingMode(mode)
        }
        _uiState.update {
            it.copy(toastMessage = "HDR & Color Fix: ${mode.label}")
        }
        if (statsForNerdsEnabled.value) {
            playerManager.syncNetworkStats()
        }
    }

    fun setNetworkTransportMode(mode: NetworkTransportMode) {
        playerManager.setPreferredTransportMode(mode, reloadActiveStream = true)
        viewModelScope.launch {
            prefsRepo.updateNetworkTransportMode(mode)
        }
        _uiState.update {
            it.copy(toastMessage = "Network engine set to ${mode.label}")
        }
        if (statsForNerdsEnabled.value) {
            playerManager.syncNetworkStats()
        }
    }

    // ==================== CLOUDFLARE 1.1.1.1 DoH & NORDVPN ====================

    fun refreshSystemVpnStatus() {
        val appCtx = getApplication<Application>()
        val sysVpn = SystemVpnMonitor.isSystemVpnActive(appCtx)
        _networkPrivacyState.update {
            it.copy(
                systemVpnActive = sysVpn,
                nordLynxTunnelUp = nordLynxController.isTunnelUp
            )
        }
        // Populate live 118+ countries & cities catalog when sheet opens if still on offline list
        if (_networkPrivacyState.value.allLocations.size <= NordVpnLocationCatalog.FALLBACK_COUNTRIES.size) {
            viewModelScope.launch {
                val liveLocations = nordVpnClient.fetchAllLocations()
                if (liveLocations.isNotEmpty()) {
                    _networkPrivacyState.update { it.copy(allLocations = liveLocations) }
                }
            }
        }
        if (statsForNerdsEnabled.value) {
            playerManager.syncNetworkStats()
        }
    }

    fun setPrivateDnsMode(mode: PrivateDnsMode) {
        val current = _networkPrivacyState.value
        val socksConfig = buildCurrentSocksFallbackConfig(current)
        playerManager.applyNetworkPrivacyConfig(
            dnsMode = mode,
            nordConfig = socksConfig,
            reloadActiveStream = !current.nordLynxTunnelUp
        )
        _networkPrivacyState.update {
            it.copy(privateDnsMode = mode, probeResult = null)
        }
        viewModelScope.launch {
            prefsRepo.updatePrivateDnsMode(mode)
            if (current.nordVpnLoggedIn && current.nordVpnEnabled && activeNordLynxKey.isNotBlank()) {
                connectNordLynxInternal(
                    location = current.selectedLocation,
                    dnsMode = mode,
                    reloadActiveStream = true,
                    autoProbe = false
                )
            }
        }
        _uiState.update {
            it.copy(toastMessage = "Private DNS set to ${mode.label}")
        }
        if (statsForNerdsEnabled.value) {
            playerManager.syncNetworkStats()
        }
    }

    fun loginNordVpnWithConfiguredSecret() {
        val configuredToken = configuredBuildToken()
        if (configuredToken.isBlank()) {
            _networkPrivacyState.update {
                it.copy(loginError = "No NordVPN token configured in build secrets. Paste your token below.")
            }
            return
        }
        loginNordVpnWithToken(configuredToken)
    }

    fun loginNordVpnWithToken(token: String) {
        val trimmed = token.trim()
        if (trimmed.isBlank()) {
            _networkPrivacyState.update { it.copy(loginError = "Enter your NordVPN Access Key.") }
            return
        }
        val wasAlreadyLoggedIn = _networkPrivacyState.value.nordVpnLoggedIn
        viewModelScope.launch {
            _networkPrivacyState.update { it.copy(isLoggingInNord = true, loginError = null) }
            when (val result = nordVpnClient.loginWithAccessToken(trimmed)) {
                is NordVpnLoginResult.Success -> {
                    activeNordUsername = result.credentials.username
                    activeNordPassword = result.credentials.password
                    activeNordLynxKey = result.credentials.nordLynxPrivateKey

                    val locations = result.locations.ifEmpty { NordVpnLocationCatalog.FALLBACK_COUNTRIES }
                    val servers = result.servers.ifEmpty { NordVpnCatalog.DEFAULT_SERVERS }
                    val currentState = _networkPrivacyState.value
                    val chosenLocation = NordVpnLocationCatalog.findByCountryAndCity(
                        countryId = currentState.selectedLocation.countryId,
                        cityId = currentState.selectedLocation.cityId,
                        available = locations
                    )
                    val effectiveDnsMode = if (currentState.privateDnsMode == PrivateDnsMode.SYSTEM) {
                        PrivateDnsMode.CLOUDFLARE_1111
                    } else {
                        currentState.privateDnsMode
                    }

                    if (effectiveDnsMode != currentState.privateDnsMode) {
                        prefsRepo.updatePrivateDnsMode(effectiveDnsMode)
                    }
                    prefsRepo.saveNordVpnCredentials(
                        credentials = result.credentials,
                        serverHost = currentState.selectedNordServerHost,
                        serverLabel = chosenLocation.displayLabel,
                        location = chosenLocation,
                        enableImmediately = true
                    )

                    _networkPrivacyState.update {
                        it.copy(
                            privateDnsMode = effectiveDnsMode,
                            nordVpnLoggedIn = true,
                            nordVpnEnabled = true,
                            selectedLocation = chosenLocation,
                            allLocations = locations,
                            selectedNordServerLabel = chosenLocation.displayLabel,
                            availableNordServers = servers,
                            isLoggingInNord = false,
                            loginError = null,
                            probeResult = null
                        )
                    }

                    if (activeNordLynxKey.isNotBlank()) {
                        connectNordLynxInternal(
                            location = chosenLocation,
                            dnsMode = effectiveDnsMode,
                            reloadActiveStream = true,
                            autoProbe = true
                        )
                    } else {
                        // Fallback to SOCKS5 only if account returned no NordLynx key
                        val fallbackHost = NordVpnCatalog.findByHostname(currentState.selectedNordServerHost, servers)
                        playerManager.applyNetworkPrivacyConfig(
                            dnsMode = effectiveDnsMode,
                            nordConfig = DynamicSocksProxyManager.ActiveConfig(
                                enabled = true,
                                host = fallbackHost.hostname,
                                port = fallbackHost.port,
                                username = activeNordUsername,
                                password = activeNordPassword
                            ),
                            reloadActiveStream = true
                        )
                        probeNetworkPrivacyRoute()
                    }

                    _uiState.update {
                        it.copy(
                            toastMessage = if (wasAlreadyLoggedIn) {
                                "NordVPN key updated · ${chosenLocation.displayLabel}"
                            } else {
                                "Connected: ${effectiveDnsMode.shortBadge.ifBlank { "DNS" }} + NordVPN (${chosenLocation.displayLabel})"
                            }
                        )
                    }
                }
                is NordVpnLoginResult.Error -> {
                    _networkPrivacyState.update {
                        it.copy(isLoggingInNord = false, loginError = result.message)
                    }
                }
            }
        }
    }

    /**
     * Called by MainActivity after Android's built-in 1-tap VPN consent dialog returns.
     */
    fun onVpnPermissionResult(granted: Boolean) {
        val targetLoc = pendingNordLynxLocation ?: _networkPrivacyState.value.selectedLocation
        val targetDns = pendingNordLynxDnsMode ?: _networkPrivacyState.value.privateDnsMode
        pendingNordLynxLocation = null
        pendingNordLynxDnsMode = null
        if (!granted) {
            _networkPrivacyState.update {
                it.copy(
                    isConnectingVpn = false,
                    nordVpnEnabled = false,
                    nordLynxTunnelUp = false,
                    loginError = "Android VPN permission is required to connect in-app NordLynx."
                )
            }
            viewModelScope.launch { prefsRepo.updateNordVpnEnabled(false) }
            return
        }
        viewModelScope.launch {
            connectNordLynxInternal(
                location = targetLoc,
                dnsMode = targetDns,
                reloadActiveStream = true,
                autoProbe = true
            )
        }
    }

    fun selectNordVpnLocation(location: NordVpnLocation) {
        val current = _networkPrivacyState.value
        _networkPrivacyState.update {
            it.copy(
                selectedLocation = location,
                selectedNordServerLabel = location.displayLabel,
                loginError = null,
                probeResult = null
            )
        }
        viewModelScope.launch {
            prefsRepo.updateNordVpnLocation(location)
            if (current.nordVpnLoggedIn && current.nordVpnEnabled) {
                if (activeNordLynxKey.isNotBlank()) {
                    connectNordLynxInternal(
                        location = location,
                        dnsMode = current.privateDnsMode,
                        reloadActiveStream = true,
                        autoProbe = true
                    )
                } else {
                    _networkPrivacyState.update {
                        it.copy(loginError = "Replace/re-enter your NordVPN Access Key to activate all-countries NordLynx.")
                    }
                }
            }
        }
        _uiState.update {
            it.copy(toastMessage = "NordVPN location set to ${location.displayLabel}")
        }
    }

    fun setNordVpnEnabled(enabled: Boolean) {
        val current = _networkPrivacyState.value
        val hasCreds = activeNordLynxKey.isNotBlank() ||
            (activeNordUsername.isNotBlank() && activeNordPassword.isNotBlank())
        if (enabled && !hasCreds) {
            _networkPrivacyState.update {
                it.copy(loginError = "Log in with your NordVPN Access Key first.")
            }
            return
        }
        _networkPrivacyState.update {
            it.copy(nordVpnEnabled = enabled, loginError = null, probeResult = null)
        }
        viewModelScope.launch {
            prefsRepo.updateNordVpnEnabled(enabled)
            if (enabled) {
                if (activeNordLynxKey.isNotBlank()) {
                    connectNordLynxInternal(
                        location = current.selectedLocation,
                        dnsMode = current.privateDnsMode,
                        reloadActiveStream = true,
                        autoProbe = true
                    )
                } else {
                    playerManager.applyNetworkPrivacyConfig(
                        dnsMode = current.privateDnsMode,
                        nordConfig = buildCurrentSocksFallbackConfig(_networkPrivacyState.value),
                        reloadActiveStream = true
                    )
                    probeNetworkPrivacyRoute()
                }
            } else {
                smartVpnFailover.suppressForCurrentSession()
                nordLynxController.disconnect()
                playerManager.applyNetworkPrivacyConfig(
                    dnsMode = current.privateDnsMode,
                    nordConfig = DynamicSocksProxyManager.ActiveConfig(),
                    reloadActiveStream = true
                )
                _networkPrivacyState.update {
                    it.copy(
                        nordLynxTunnelUp = false,
                        activeNordLynxHostname = "",
                        isConnectingVpn = false,
                        systemVpnActive = SystemVpnMonitor.isSystemVpnActive(getApplication())
                    )
                }
            }
            if (statsForNerdsEnabled.value) {
                playerManager.syncNetworkStats()
            }
        }
        _uiState.update {
            it.copy(
                toastMessage = if (enabled) {
                    "Connecting NordVPN (${current.selectedLocation.displayLabel})…"
                } else {
                    "NordVPN disconnected"
                }
            )
        }
    }

    fun selectNordVpnServer(server: NordVpnServer) {
        val current = _networkPrivacyState.value
        val matchedLoc = current.allLocations.firstOrNull {
            it.countryName.equals(server.country, ignoreCase = true) && it.cityId == null
        } ?: current.selectedLocation
        selectNordVpnLocation(matchedLoc)
    }

    fun logoutNordVpn() {
        activeNordUsername = ""
        activeNordPassword = ""
        activeNordLynxKey = ""
        pendingNordLynxLocation = null
        pendingNordLynxDnsMode = null
        val current = _networkPrivacyState.value
        _networkPrivacyState.update {
            it.copy(
                nordVpnLoggedIn = false,
                nordVpnEnabled = false,
                smartAutoVpnFailoverEnabled = false,
                nordLynxTunnelUp = false,
                activeNordLynxHostname = "",
                isConnectingVpn = false,
                loginError = null,
                probeResult = null
            )
        }
        viewModelScope.launch {
            nordLynxController.disconnect()
            playerManager.applyNetworkPrivacyConfig(
                dnsMode = current.privateDnsMode,
                nordConfig = DynamicSocksProxyManager.ActiveConfig(),
                reloadActiveStream = true
            )
            prefsRepo.clearNordVpnCredentials()
            _networkPrivacyState.update {
                it.copy(systemVpnActive = SystemVpnMonitor.isSystemVpnActive(getApplication()))
            }
            if (statsForNerdsEnabled.value) {
                playerManager.syncNetworkStats()
            }
        }
        _uiState.update {
            it.copy(toastMessage = "Signed out of NordVPN")
        }
    }

    /**
     * Disables both Cloudflare 1.1.1.1 / Google 8.8.8.8 Private DNS (back to System DNS) and
     * in-app NordVPN NordLynx/SOCKS5 routing in a single tap, while keeping the saved NordVPN key
     * & selected location intact so the user can re-enable anytime without re-entering their key.
     */
    fun disableAllPrivacyRouting() {
        smartVpnFailover.suppressForCurrentSession()
        pendingNordLynxLocation = null
        pendingNordLynxDnsMode = null
        _networkPrivacyState.update {
            it.copy(
                privateDnsMode = PrivateDnsMode.SYSTEM,
                nordVpnEnabled = false,
                nordLynxTunnelUp = false,
                activeNordLynxHostname = "",
                isConnectingVpn = false,
                loginError = null,
                probeResult = null
            )
        }
        viewModelScope.launch {
            nordLynxController.disconnect()
            playerManager.applyNetworkPrivacyConfig(
                dnsMode = PrivateDnsMode.SYSTEM,
                nordConfig = DynamicSocksProxyManager.ActiveConfig(),
                reloadActiveStream = true
            )
            prefsRepo.updatePrivateDnsMode(PrivateDnsMode.SYSTEM)
            prefsRepo.updateNordVpnEnabled(false)
            _networkPrivacyState.update {
                it.copy(systemVpnActive = SystemVpnMonitor.isSystemVpnActive(getApplication()))
            }
            if (statsForNerdsEnabled.value) {
                playerManager.syncNetworkStats()
            }
        }
        _uiState.update {
            it.copy(toastMessage = "1.1.1.1 & NordVPN disabled (Direct ISP)")
        }
    }

    private suspend fun connectNordLynxInternal(
        location: NordVpnLocation,
        dnsMode: PrivateDnsMode,
        reloadActiveStream: Boolean,
        autoProbe: Boolean
    ) {
        val privateKey = activeNordLynxKey.trim()
        if (privateKey.isBlank()) return

        // Request Android's built-in 1-tap VPN consent dialog if not yet approved (stays inside CineStream)
        val consentIntent = nordLynxController.prepareVpnPermissionIntent()
        if (consentIntent != null) {
            pendingNordLynxLocation = location
            pendingNordLynxDnsMode = dnsMode
            _networkPrivacyState.update { it.copy(isConnectingVpn = true, loginError = null) }
            _vpnConsentEvents.tryEmit(consentIntent)
            return
        }

        _networkPrivacyState.update { it.copy(isConnectingVpn = true, loginError = null) }
        val endpoint = nordVpnClient.fetchRecommendedNordLynxServer(location)
        if (endpoint == null) {
            _networkPrivacyState.update {
                it.copy(
                    isConnectingVpn = false,
                    loginError = "No NordLynx server responded for ${location.displayLabel}. Try another location."
                )
            }
            return
        }

        // Disable OkHttp SOCKS5 so traffic routes cleanly through the native WireGuard tunnel
        playerManager.applyNetworkPrivacyConfig(
            dnsMode = dnsMode,
            nordConfig = DynamicSocksProxyManager.ActiveConfig(),
            reloadActiveStream = false
        )

        val connectResult = nordLynxController.connect(
            privateKey = privateKey,
            endpoint = endpoint,
            dnsMode = dnsMode
        )

        if (connectResult.isSuccess) {
            val sysVpn = SystemVpnMonitor.isSystemVpnActive(getApplication())
            _networkPrivacyState.update {
                it.copy(
                    nordVpnEnabled = true,
                    nordLynxTunnelUp = true,
                    isConnectingVpn = false,
                    activeNordLynxHostname = endpoint.hostname,
                    selectedNordServerHost = endpoint.hostname,
                    selectedNordServerLabel = location.displayLabel,
                    systemVpnActive = sysVpn,
                    loginError = null
                )
            }
            playerManager.applyNetworkPrivacyConfig(
                dnsMode = dnsMode,
                nordConfig = DynamicSocksProxyManager.ActiveConfig(),
                nordLynxActive = true,
                nordLynxHost = endpoint.hostname,
                reloadActiveStream = reloadActiveStream
            )
            if (statsForNerdsEnabled.value) {
                playerManager.syncNetworkStats()
            }
            if (autoProbe) {
                delay(400L) // allow TUN routes to settle before tracing exit IP
                probeNetworkPrivacyRoute()
            }
        } else {
            val err = connectResult.exceptionOrNull()?.message ?: "Unable to establish NordLynx tunnel"
            _networkPrivacyState.update {
                it.copy(
                    isConnectingVpn = false,
                    nordLynxTunnelUp = false,
                    loginError = "NordLynx connection failed: $err"
                )
            }
        }
    }

    fun probeNetworkPrivacyRoute() {
        viewModelScope.launch {
            refreshSystemVpnStatus()
            val state = _networkPrivacyState.value
            _networkPrivacyState.update { it.copy(isProbingRoute = true) }
            val activeHost = state.activeNordLynxHostname.ifBlank { state.selectedLocation.displayLabel }
            val result = nordVpnClient.probeActiveRoute(
                activeStreamingClient = playerManager.okHttpClient,
                dnsMode = state.privateDnsMode,
                nordEnabled = state.nordVpnLoggedIn && state.nordVpnEnabled,
                nordServerHost = activeHost,
                systemVpnActive = state.systemVpnActive || state.nordLynxTunnelUp
            )
            _networkPrivacyState.update {
                it.copy(isProbingRoute = false, probeResult = result)
            }
        }
    }

    fun setSmartAutoVpnFailoverEnabled(enabled: Boolean) {
        val current = _networkPrivacyState.value
        if (enabled && !current.nordVpnLoggedIn) {
            _networkPrivacyState.update {
                it.copy(loginError = "Log in with your NordVPN Access Key to enable Smart Auto-VPN Failover.")
            }
            return
        }
        _networkPrivacyState.update { it.copy(smartAutoVpnFailoverEnabled = enabled) }
        viewModelScope.launch {
            prefsRepo.updateSmartAutoVpnFailover(enabled)
        }
        _uiState.update {
            it.copy(
                toastMessage = if (enabled) {
                    "Smart Auto-VPN Failover enabled (${current.selectedLocation.displayLabel})"
                } else {
                    "Smart Auto-VPN Failover disabled"
                }
            )
        }
    }

    private fun handleSmartVpnStallCandidate(estimatedBps: Long) {
        val privacy = _networkPrivacyState.value
        val isLocal = _uiState.value.activeSession?.isLocalFile ?: false
        val isNordActive = privacy.nordVpnEnabled || privacy.nordLynxTunnelUp || privacy.systemVpnActive
        val shouldFailover = smartVpnFailover.recordRebufferStall(
            isFeatureEnabled = privacy.smartAutoVpnFailoverEnabled,
            hasNordCredentials = privacy.nordVpnLoggedIn,
            isNordAlreadyActive = isNordActive,
            isLocalMedia = isLocal,
            estimatedBandwidthBps = estimatedBps
        )
        if (shouldFailover) {
            triggerSmartVpnFailover("Direct ISP stalled")
        }
    }

    private fun handleSmartVpnFatalNetworkError(reason: String): Boolean {
        val privacy = _networkPrivacyState.value
        val isLocal = _uiState.value.activeSession?.isLocalFile ?: false
        val isNordActive = privacy.nordVpnEnabled || privacy.nordLynxTunnelUp || privacy.systemVpnActive
        val shouldFailover = smartVpnFailover.recordFatalNetworkError(
            isFeatureEnabled = privacy.smartAutoVpnFailoverEnabled,
            hasNordCredentials = privacy.nordVpnLoggedIn,
            isNordAlreadyActive = isNordActive,
            isLocalMedia = isLocal
        )
        if (shouldFailover) {
            triggerSmartVpnFailover("Upstream error ($reason)")
            return true
        }
        return false
    }

    private fun triggerSmartVpnFailover(triggerReason: String) {
        val current = _networkPrivacyState.value
        val loc = current.selectedLocation
        _uiState.update {
            it.copy(toastMessage = "$triggerReason → Auto-connecting NordVPN (${loc.displayLabel})…")
        }
        viewModelScope.launch {
            if (activeNordLynxKey.isNotBlank()) {
                connectNordLynxInternal(
                    location = loc,
                    dnsMode = current.privateDnsMode,
                    reloadActiveStream = true,
                    autoProbe = false
                )
            } else if (activeNordUsername.isNotBlank() && activeNordPassword.isNotBlank()) {
                _networkPrivacyState.update { it.copy(nordVpnEnabled = true) }
                playerManager.applyNetworkPrivacyConfig(
                    dnsMode = current.privateDnsMode,
                    nordConfig = buildCurrentSocksFallbackConfig(_networkPrivacyState.value),
                    reloadActiveStream = true
                )
            }
        }
    }

    fun launchCompanionVpnApp(packageName: String) {
        // Kept as no-op fallback; all 118+ NordVPN countries run natively inside CineStream.
    }

    private fun buildCurrentSocksFallbackConfig(state: NetworkPrivacyUiState): DynamicSocksProxyManager.ActiveConfig {
        val useSocks = state.nordVpnLoggedIn &&
            state.nordVpnEnabled &&
            activeNordLynxKey.isBlank() &&
            activeNordUsername.isNotBlank() &&
            activeNordPassword.isNotBlank()
        return if (useSocks) {
            DynamicSocksProxyManager.ActiveConfig(
                enabled = true,
                host = state.selectedNordServerHost,
                port = NordVpnServer.DEFAULT_SOCKS5_PORT,
                username = activeNordUsername,
                password = activeNordPassword
            )
        } else {
            DynamicSocksProxyManager.ActiveConfig()
        }
    }

    fun retryWithDecoderMode(mode: VideoDecoderMode) {
        playerManager.retryWithDecoderMode(mode)
        _uiState.update {
            it.copy(toastMessage = "Retrying stream with ${mode.label}")
        }
        if (statsForNerdsEnabled.value) {
            playerManager.syncNetworkStats()
        }
    }

    fun skipBadSegmentAndRetry() {
        playerManager.skipBadSegmentAndRetry(deltaMs = 5_000L)
        _uiState.update {
            it.copy(toastMessage = "Skipped +5s past bad frame (cache bypassed)")
        }
    }

    private fun startJsonImdbEnrichment(initialItems: List<JsonPlaylistItem>) {
        jsonEnrichJob?.cancel()
        jsonEnrichJob = viewModelScope.launch {
            val needsEnrichment = initialItems.filter { item ->
                if (item.isYouTube) {
                    false
                } else if (item.isCollection) {
                    item.imageUrl.isNullOrBlank() ||
                        item.imdbRating.isNullOrBlank() ||
                        item.collectionMovies.any { m ->
                            m.imageUrl.isNullOrBlank() ||
                                m.imdbRating.isNullOrBlank() ||
                                m.imdbId.isNullOrBlank() ||
                                m.releaseYear.isNullOrBlank()
                        }
                } else {
                    item.imageUrl.isNullOrBlank() ||
                        item.imdbRating.isNullOrBlank() ||
                        item.imdbId.isNullOrBlank()
                }
            }
            if (needsEnrichment.isEmpty()) return@launch

            _jsonPlaylistState.update { it.copy(isEnrichingImdb = true) }
            try {
                val semaphore = Semaphore(2)
                val updatedMap = coroutineScope {
                    needsEnrichment.map { item ->
                        async {
                            if (item.isCollection) {
                                val enrichedCollection = ImdbMetadataClient.enrichCollectionItem(
                                    collection = item,
                                    concurrency = 2
                                ) { imdbId, titleQuery, releaseYear ->
                                    imdbClient.lookup(
                                        imdbId = imdbId,
                                        titleQuery = titleQuery,
                                        releaseYear = releaseYear
                                    )
                                }
                                // Push incremental collection updates live so an already-open CollectionDetailSheet refreshes immediately
                                if (enrichedCollection != item) {
                                    _jsonPlaylistState.update { state ->
                                        MultiJsonPlaylistReducer.applyImdbUpdates(
                                            state,
                                            mapOf(item.id to enrichedCollection)
                                        )
                                    }
                                    item.id to enrichedCollection
                                } else {
                                    null
                                }
                            } else {
                                semaphore.withPermit {
                                    val info = imdbClient.lookup(
                                        imdbId = item.imdbId,
                                        titleQuery = item.title,
                                        releaseYear = item.releaseYear,
                                        isSeries = item.isSeries
                                    )
                                    if (info != null) {
                                        item.id to item.copy(
                                            imageUrl = item.imageUrl ?: info.posterUrl,
                                            imdbId = item.imdbId ?: info.imdbId,
                                            imdbRating = item.imdbRating ?: info.rating,
                                            releaseYear = item.releaseYear ?: info.year,
                                            description = item.description ?: info.plot ?: info.cast,
                                            groupTitle = if (item.groupTitle == "Movies" && !info.genres.isNullOrBlank()) {
                                                info.genres
                                            } else {
                                                item.groupTitle
                                            }
                                        )
                                    } else {
                                        null
                                    }
                                }
                            }
                        }
                    }.awaitAll().filterNotNull().toMap()
                }
                if (updatedMap.isNotEmpty()) {
                    _jsonPlaylistState.update { state ->
                        MultiJsonPlaylistReducer.applyImdbUpdates(state, updatedMap)
                    }
                }
            } finally {
                _jsonPlaylistState.update { it.copy(isEnrichingImdb = false) }
            }
        }
    }

    private suspend fun enrichSamplesWithImdb() {
        val current = _sampleStreams.value
        val semaphore = Semaphore(2)
        val enriched = coroutineScope {
            current.map { sample ->
                async {
                    if (sample.imdbId == null) return@async sample
                    semaphore.withPermit {
                        val info = imdbClient.lookup(
                            imdbId = sample.imdbId,
                            titleQuery = sample.title,
                            releaseYear = sample.releaseYear
                        )
                        if (info != null) {
                            sample.copy(
                                posterUrl = sample.posterUrl ?: info.posterUrl,
                                imdbId = sample.imdbId ?: info.imdbId,
                                imdbRating = sample.imdbRating ?: info.rating,
                                releaseYear = sample.releaseYear ?: info.year
                            )
                        } else {
                            sample
                        }
                    }
                }
            }.awaitAll()
        }
        _sampleStreams.value = enriched
    }

    fun playHistoryItem(item: MediaHistoryEntity) {
        viewModelScope.launch {
            val format = runCatching { StreamFormat.valueOf(item.formatName) }
                .getOrDefault(MediaFormatDetector.detectFormat(item.sourceUri))
            val subs = mutableListOf<ExternalSubtitle>()
            if (!item.subtitleUri.isNullOrBlank()) {
                val mime = item.subtitleMimeType
                    ?: subtitleHelper.detectMimeFromName(item.subtitleName ?: item.subtitleUri)
                    ?: androidx.media3.common.MimeTypes.APPLICATION_SUBRIP
                subs.add(
                    ExternalSubtitle(
                        id = "saved_${item.id}",
                        uri = item.subtitleUri,
                        label = item.subtitleName ?: "Saved Subtitle",
                        mimeType = mime,
                        formatBadge = subtitleHelper.mimeToBadge(mime),
                        isLocalFile = item.subtitleUri.startsWith("content://") || item.subtitleUri.startsWith("file://")
                    )
                )
            }
            val resumeMs = if (item.durationMs > 0 && item.lastPositionMs < item.durationMs - 5_000L) {
                item.lastPositionMs
            } else {
                0L
            }

            // Re-attach mirrors, headers & playlist external audio URLs if this item still exists in an active JSON playlist
            val matchingPlaylistItem = _jsonPlaylistState.value.allItems.firstOrNull { candidate ->
                (item.seriesId != null && candidate.id == item.seriesId) ||
                    candidate.url == item.sourceUri ||
                    candidate.collectionMovies.any { it.url == item.sourceUri || (item.episodeId != null && it.id == item.episodeId) } ||
                    candidate.seasons.any { s -> s.episodes.any { it.url == item.sourceUri || (item.episodeId != null && it.id == item.episodeId) } }
            }
            val matchingEpisode = if (matchingPlaylistItem != null) {
                matchingPlaylistItem.seasons.flatMap { it.episodes }.firstOrNull {
                    (item.episodeId != null && it.id == item.episodeId) || it.url == item.sourceUri
                }
            } else {
                null
            }
            val matchingCollectionMovie = if (matchingPlaylistItem != null && matchingEpisode == null) {
                matchingPlaylistItem.collectionMovies.firstOrNull {
                    (item.episodeId != null && it.id == item.episodeId) || it.url == item.sourceUri
                }
            } else {
                null
            }
            val resolvedHeaders = matchingEpisode?.headers
                ?: matchingCollectionMovie?.headers
                ?: matchingPlaylistItem?.headers.orEmpty()
            val localSidecar = if (item.isLocalFile && item.sourceUri.startsWith("file://", ignoreCase = true)) {
                val localPath = runCatching { Uri.parse(item.sourceUri).path }.getOrNull().orEmpty()
                OfflineDownloadManager.readOfflineSidecarAudio(localPath)?.let { sidecar ->
                    val mediaParent = File(localPath).parentFile
                    val audioFile = if (mediaParent != null) File(mediaParent, sidecar.relativePath) else null
                    if (audioFile != null && audioFile.exists()) {
                        sidecar to ExternalAudioTrack(
                            id = sidecar.id,
                            url = Uri.fromFile(audioFile).toString(),
                            label = sidecar.label,
                            language = sidecar.language,
                            formatBadge = sidecar.formatBadge,
                            isHls = sidecar.isHls,
                            isDash = false
                        )
                    } else {
                        null
                    }
                }
            } else {
                null
            }

            val resolvedAudioSpecs = matchingEpisode?.externalAudios
                ?: matchingCollectionMovie?.externalAudios
                ?: matchingPlaylistItem?.externalAudios.orEmpty()
            val audioBundle = if (localSidecar == null) {
                PlaylistAudioResolver.resolve(
                    specs = resolvedAudioSpecs,
                    okHttpClient = playerManager.okHttpClient,
                    headers = resolvedHeaders
                )
            } else {
                null
            }
            val effectiveExternalAudios = localSidecar?.let { listOf(it.second) }
                ?: audioBundle?.tracks.orEmpty()
            val effectiveAutoAudioId = localSidecar?.second?.id ?: audioBundle?.autoSelectAudioId
            val effectiveInitialDelay = localSidecar?.first?.delayMs ?: audioBundle?.initialDelayMs

            startPlayback(
                title = item.title,
                sourceUri = item.sourceUri,
                format = format,
                isLocalFile = item.isLocalFile,
                initialSubtitles = subs,
                initialExternalAudios = effectiveExternalAudios,
                autoSelectAudioId = effectiveAutoAudioId,
                initialAudioDelayMs = effectiveInitialDelay,
                resumePositionMs = resumeMs,
                mirrors = matchingEpisode?.mirrors
                    ?: matchingCollectionMovie?.mirrors
                    ?: matchingPlaylistItem?.mirrors.orEmpty(),
                headers = resolvedHeaders,
                seriesItemId = item.seriesId,
                seriesTitle = item.seriesTitle,
                seasonNumber = item.seasonNumber,
                episodeNumber = item.episodeNumber,
                episodeId = item.episodeId,
                episodeCodeLabel = ContinueWatchingHelper.formatEpisodeCode(item.seasonNumber, item.episodeNumber),
                posterUrl = item.posterUrl ?: matchingCollectionMovie?.imageUrl ?: matchingPlaylistItem?.imageUrl,
                playlistId = item.playlistId
            )
        }
    }

    fun dismissContinueWatchingItem(item: MediaHistoryEntity) {
        viewModelScope.launch {
            historyRepo.clearResumeProgress(item.id)
        }
        _uiState.update { it.copy(toastMessage = "Removed from Continue Watching") }
    }

    fun handleExternalIntentUri(uri: Uri) {
        viewModelScope.launch {
            val uriStr = uri.toString()
            if (!MediaFormatDetector.isValidMediaLink(uriStr)) return@launch
            if (uri.scheme == "content" || uri.scheme == "file") {
                openLocalVideo(uri)
            } else {
                _uiState.update {
                    it.copy(
                        urlInput = uriStr,
                        detectedFormat = MediaFormatDetector.detectFormat(uriStr)
                    )
                }
                launchFromUrlInput()
            }
        }
    }

    private suspend fun startPlayback(
        title: String,
        sourceUri: String,
        format: StreamFormat,
        isLocalFile: Boolean,
        initialSubtitles: List<ExternalSubtitle>,
        initialExternalAudios: List<ExternalAudioTrack> = emptyList(),
        autoSelectAudioId: String? = null,
        initialAudioDelayMs: Long? = null,
        resumePositionMs: Long? = null,
        mirrors: List<String> = emptyList(),
        headers: Map<String, String> = emptyMap(),
        seriesItemId: String? = null,
        seriesTitle: String? = null,
        seasonNumber: Int? = null,
        episodeNumber: Int? = null,
        episodeId: String? = null,
        episodeCodeLabel: String? = null,
        posterUrl: String? = null,
        playlistId: String? = null,
        youtubeVideoId: String? = null,
        isYouTubeMusic: Boolean = false,
        channelOrArtist: String? = null,
        resumeSession: Boolean = false
    ) {
        val parsedYt = YouTubeUrlParser.parse(sourceUri)
        val resolvedYtVideoId = youtubeVideoId ?: parsedYt?.videoId
        val isYouTube = !resolvedYtVideoId.isNullOrBlank() || format.isYouTubeFormat
        val effectiveFormat = when {
            isYouTube && (isYouTubeMusic || parsedYt?.isYouTubeMusic == true || format == StreamFormat.YOUTUBE_MUSIC) ->
                StreamFormat.YOUTUBE_MUSIC
            isYouTube -> StreamFormat.YOUTUBE
            else -> format
        }

        if (!isYouTube) {
            smartVpnFailover.onNewMediaSession(sourceUri)
        }
        val existingRecord = historyRepo.getBySourceUri(sourceUri)
        val mergedSubs = initialSubtitles.ifEmpty {
            val savedUri = existingRecord?.subtitleUri
            if (!savedUri.isNullOrBlank()) {
                val mime = existingRecord.subtitleMimeType
                    ?: subtitleHelper.detectMimeFromName(existingRecord.subtitleName ?: savedUri)
                    ?: androidx.media3.common.MimeTypes.APPLICATION_SUBRIP
                listOf(
                    ExternalSubtitle(
                        id = "saved_${existingRecord.id}",
                        uri = savedUri,
                        label = existingRecord.subtitleName ?: "Saved Subtitle",
                        mimeType = mime,
                        formatBadge = subtitleHelper.mimeToBadge(mime),
                        isLocalFile = savedUri.startsWith("content://") || savedUri.startsWith("file://")
                    )
                )
            } else {
                emptyList()
            }
        }

        val startPos = resumePositionMs ?: run {
            if (existingRecord != null &&
                existingRecord.durationMs > 0L &&
                existingRecord.lastPositionMs in 3_000L until (existingRecord.durationMs - 5_000L)
            ) {
                existingRecord.lastPositionMs
            } else {
                0L
            }
        }

        val restoredSubOffset = AudioDelayMath.clampDelayMs(existingRecord?.subtitleOffsetMs ?: 0L)
        val savedAudioDelay = existingRecord?.audioDelayMs ?: 0L
        val effectiveInitialAudioDelay = if (savedAudioDelay != 0L) {
            savedAudioDelay
        } else {
            initialAudioDelayMs ?: 0L
        }
        val restoredAudioDelay = AudioDelayMath.clampDelayMs(effectiveInitialAudioDelay)
        if (!isYouTube) {
            playerManager.setAudioDelayMs(restoredAudioDelay, realignPlayback = false)
            playerManager.setEmbeddedSubtitleDelayMs(restoredSubOffset, realignPlayback = false)
        } else {
            youtubeSessionGeneration++
            playerManager.clearEditionSession()
            playerManager.stopAndTrimBuffers()
            _youtubePlaybackState.value = PlayerPlaybackState(isBuffering = true)
            _youtubeProgressState.value = PlaybackProgressState(currentPositionMs = startPos)
        }

        val session = ActiveMediaSession(
            title = if (isYouTube) com.example.model.youTubeHistoryTitle(title, seriesTitle ?: existingRecord?.seriesTitle) else title,
            sourceUri = sourceUri,
            format = effectiveFormat,
            isLocalFile = isLocalFile,
            externalSubtitles = mergedSubs,
            externalAudios = initialExternalAudios,
            subtitleOffsetMs = restoredSubOffset,
            mirrors = mirrors,
            headers = headers,
            seriesItemId = seriesItemId ?: existingRecord?.seriesId,
            seriesTitle = seriesTitle ?: existingRecord?.seriesTitle,
            seasonNumber = if (isYouTube) null else seasonNumber ?: existingRecord?.seasonNumber,
            episodeNumber = if (isYouTube) com.example.model.episodeInTitle(title) else episodeNumber ?: existingRecord?.episodeNumber,
            episodeId = episodeId ?: existingRecord?.episodeId,
            episodeCodeLabel = if (isYouTube) com.example.model.episodeInTitle(title)?.let { "Ep $it" }
                else episodeCodeLabel ?: ContinueWatchingHelper.formatEpisodeCode(
                seasonNumber ?: existingRecord?.seasonNumber,
                episodeNumber ?: existingRecord?.episodeNumber
            ),
            posterUrl = posterUrl ?: existingRecord?.posterUrl,
            playlistId = playlistId ?: existingRecord?.playlistId,
            youtubeVideoId = resolvedYtVideoId,
            isYouTubeMusic = isYouTubeMusic || effectiveFormat == StreamFormat.YOUTUBE_MUSIC,
            channelOrArtist = channelOrArtist,
            startPositionMs = startPos,
            sessionGeneration = youtubeSessionGeneration
        )

        val autoLoadedAudioToast = if (!isYouTube && initialExternalAudios.isNotEmpty()) {
            val activeLabel = initialExternalAudios.firstOrNull { it.id == autoSelectAudioId }?.label
                ?: initialExternalAudios.first().label
            val sourceTag = if (isLocalFile) "offline" else "playlist"
            if (initialExternalAudios.size == 1) {
                "Loaded $sourceTag audio: $activeLabel"
            } else {
                "Loaded ${initialExternalAudios.size} $sourceTag audio tracks · $activeLabel"
            }
        } else {
            null
        }
        _uiState.update {
            it.copy(
                activeSession = session,
                externalAudioError = null,
                toastMessage = autoLoadedAudioToast ?: it.toastMessage
            )
        }
        clearAbLoop(silent = true)
        dismissUpNextCountdown(rememberDismissal = false)
        dismissedUpNextEpisodeId = null
        _chapters.value = emptyList()
        _secondarySubtitleState.update { it.copy(currentText = null) }

        if (!isYouTube) {
            val resolvedPairs = mergedSubs.map { sub ->
                sub to subtitleHelper.resolvePlayableSubtitleUri(sub, restoredSubOffset)
            }

            playerManager.loadMedia(
                mediaUri = sourceUri,
                format = effectiveFormat,
                externalSubtitles = resolvedPairs,
                startPositionMs = startPos,
                autoPlay = true,
                autoSelectSubtitleId = mergedSubs.lastOrNull()?.id,
                mirrors = mirrors,
                headers = headers,
                externalAudios = initialExternalAudios,
                autoSelectAudioId = autoSelectAudioId,
                mediaTitle = title,
                preserveSession = resumeSession
            )
        }

        historyRepo.recordPlayback(
            title = session.title,
            sourceUri = sourceUri,
            format = effectiveFormat,
            isLocalFile = isLocalFile,
            subtitle = mergedSubs.lastOrNull(),
            seriesId = session.seriesItemId,
            seriesTitle = session.seriesTitle,
            seasonNumber = session.seasonNumber,
            episodeNumber = session.episodeNumber,
            episodeId = session.episodeId,
            posterUrl = session.posterUrl,
            playlistId = session.playlistId
        )

        syncBackgroundAudioNotification()
        _navEvents.send(CineNavigationEvent.OpenPlayer)
    }

    // ==================== NETWORK & BUFFER STATS OVERLAY ====================

    fun toggleStatsForNerds() {
        setStatsForNerdsEnabled(!statsForNerdsEnabled.value)
    }

    fun setStatsForNerdsEnabled(enabled: Boolean) {
        if (enabled) {
            playerManager.syncNetworkStats()
        }
        viewModelScope.launch {
            prefsRepo.updateStatsForNerdsEnabled(enabled)
        }
    }

    // ==================== EXTERNAL SUBTITLES & TRACKS ====================

    fun loadExternalSubtitleFileIntoPlayer(uri: Uri) {
        val currentSession = _uiState.value.activeSession ?: return
        viewModelScope.launch {
            val newSub = subtitleHelper.buildFromLocalUri(uri)
            attachSubtitleToActiveSession(currentSession, newSub)
        }
    }

    fun loadExternalSubtitleUrlIntoPlayer(url: String) {
        val currentSession = _uiState.value.activeSession ?: return
        val trimmed = url.trim()
        if (!MediaFormatDetector.isValidMediaLink(trimmed)) {
            _uiState.update { it.copy(toastMessage = "Enter a valid http:// or https:// subtitle URL") }
            return
        }
        viewModelScope.launch {
            val newSub = subtitleHelper.buildFromRemoteUrl(trimmed)
            attachSubtitleToActiveSession(currentSession, newSub)
        }
    }

    private suspend fun attachSubtitleToActiveSession(
        currentSession: ActiveMediaSession,
        newSub: ExternalSubtitle
    ) {
        if (_uiState.value.activeSession !== currentSession) return
        val resumePos = playerManager.player.currentPosition.coerceAtLeast(0L)

        val updatedList = currentSession.externalSubtitles
            .filterNot { it.uri == newSub.uri } + newSub
        val updatedSession = currentSession.copy(
            externalSubtitles = updatedList,
            subtitleOffsetMs = 0L
        )
        _uiState.update {
            it.copy(
                activeSession = updatedSession,
                toastMessage = "Loaded subtitle: ${newSub.label} (${newSub.formatBadge})"
            )
        }

        val resolvedPairs = updatedList.map { sub ->
            sub to subtitleHelper.resolvePlayableSubtitleUri(sub, 0L)
        }

        if (_uiState.value.activeSession !== updatedSession) return
        playerManager.setEmbeddedSubtitleDelayMs(0L, realignPlayback = false)
        playerManager.loadMedia(
            mediaUri = updatedSession.sourceUri,
            format = updatedSession.format,
            externalSubtitles = resolvedPairs,
            startPositionMs = resumePos,
            autoPlay = playerManager.player.playWhenReady,
            autoSelectSubtitleId = newSub.id,
            mirrors = updatedSession.mirrors,
            headers = updatedSession.headers,
            externalAudios = updatedSession.externalAudios,
            autoSelectAudioId = playerManager.selectedExternalAudioId,
            mediaTitle = updatedSession.title,
            preserveSession = true
        )

        historyRepo.saveAttachedSubtitle(updatedSession.sourceUri, newSub)
    }

    fun attachEditionB(source: EditionSource) {
        val session = _uiState.value.activeSession?.takeUnless { it.isYouTube } ?: return
        val url = source.subtitleUrl?.trim()?.takeIf { it.toHttpUrlOrNull() != null }
        if (url == null) return playerManager.attachEditionB(source)
        viewModelScope.launch {
            val track = subtitleHelper.buildFromRemoteUrl(url)
            if (_uiState.value.activeSession !== session || !playerManager.hasLoadedMedia()) return@launch
            val label = source.subtitleLabel?.takeIf { it.isNotBlank() } ?: track.label
            playerManager.attachEditionB(source, track.copy(label = label))
        }
    }

    fun removeEditionB() = playerManager.removeEditionB()

    private var editionDocumentRequest: Pair<ActiveMediaSession, Boolean>? = null

    fun beginEditionDocument() {
        val session = _uiState.value.activeSession ?: return
        editionDocumentRequest = session to playerManager.player.playWhenReady
        // Prevent automatic PiP when the Android document picker takes focus.
        playerManager.pause()
    }

    fun finishEditionDocument(uri: Uri?, pickerUnavailable: Boolean = false) {
        val (session, resume) = editionDocumentRequest ?: return
        editionDocumentRequest = null
        viewModelScope.launch {
            val name = uri?.let { withContext(Dispatchers.IO) { subtitleHelper.resolveDisplayName(it) } }
            if (_uiState.value.activeSession !== session || !playerManager.hasLoadedMedia()) return@launch
            if (resume) playerManager.player.play()
            if (uri != null) {
                // The document grant and B both belong to this session. No history entry or
                // durable permission is needed for the second file.
                val format = MediaFormatDetector.detectFormat(uri.toString(), name)
                attachEditionB(EditionSource(name ?: "Local video", uri.toString(), format))
            } else if (pickerUnavailable) {
                _uiState.update { it.copy(toastMessage = "No file picker available. Use a link or a playlist movie.") }
            }
        }
    }

    fun loadExternalAudioUrlIntoPlayer(url: String, customLabel: String? = null) {
        val currentSession = _uiState.value.activeSession
        if (currentSession == null) {
            _uiState.update { it.copy(toastMessage = "Start a video before attaching an external audio URL") }
            return
        }
        val trimmed = url.trim()
        if (!ExternalAudioUrlInspector.isValidAudioUrl(trimmed)) {
            _uiState.update {
                it.copy(
                    externalAudioError = "Enter a valid http:// or https:// audio or .m3u8 URL",
                    toastMessage = "Enter a valid http:// or https:// audio URL"
                )
            }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingExternalAudio = true, externalAudioError = null) }
            val newAudio = ExternalAudioUrlInspector.inspectAndBuild(
                url = trimmed,
                customLabel = customLabel,
                okHttpClient = playerManager.okHttpClient,
                headers = currentSession.headers
            )
            val latestSession = _uiState.value.activeSession ?: run {
                _uiState.update { it.copy(isLoadingExternalAudio = false) }
                return@launch
            }
            val resumePos = playerManager.player.currentPosition.coerceAtLeast(0L)
            val wasPlaying = playerManager.player.playWhenReady || playbackState.value.isPlaying
            val updatedAudios = latestSession.externalAudios
                .filterNot { it.url.equals(newAudio.url, ignoreCase = true) } + newAudio
            val updatedSession = latestSession.copy(externalAudios = updatedAudios)
            _uiState.update {
                it.copy(
                    activeSession = updatedSession,
                    isLoadingExternalAudio = false,
                    externalAudioError = null,
                    toastMessage = "Attached audio: ${newAudio.label} [${newAudio.formatBadge}]"
                )
            }
            val resolvedPairs = updatedSession.externalSubtitles.map { sub ->
                sub to subtitleHelper.resolvePlayableSubtitleUri(sub, updatedSession.subtitleOffsetMs)
            }
            playerManager.loadMedia(
                mediaUri = updatedSession.sourceUri,
                format = updatedSession.format,
                externalSubtitles = resolvedPairs,
                startPositionMs = resumePos,
                autoPlay = wasPlaying,
                autoSelectSubtitleId = updatedSession.externalSubtitles.lastOrNull()?.id,
                mirrors = updatedSession.mirrors,
                headers = updatedSession.headers,
                externalAudios = updatedAudios,
                autoSelectAudioId = newAudio.id,
                mediaTitle = updatedSession.title,
                preserveSession = true
            )
        }
    }

    fun removeExternalAudioFromPlayer(audioId: String) {
        val currentSession = _uiState.value.activeSession ?: return
        val removed = currentSession.externalAudios.firstOrNull { it.id == audioId } ?: return
        viewModelScope.launch {
            val resumePos = playerManager.player.currentPosition.coerceAtLeast(0L)
            val wasPlaying = playerManager.player.playWhenReady || playbackState.value.isPlaying
            val remaining = currentSession.externalAudios.filterNot { it.id == audioId }
            val updatedSession = currentSession.copy(externalAudios = remaining)
            _uiState.update {
                it.copy(
                    activeSession = updatedSession,
                    externalAudioError = null,
                    toastMessage = "Removed external audio: ${removed.label}"
                )
            }
            val resolvedPairs = updatedSession.externalSubtitles.map { sub ->
                sub to subtitleHelper.resolvePlayableSubtitleUri(sub, updatedSession.subtitleOffsetMs)
            }
            playerManager.loadMedia(
                mediaUri = updatedSession.sourceUri,
                format = updatedSession.format,
                externalSubtitles = resolvedPairs,
                startPositionMs = resumePos,
                autoPlay = wasPlaying,
                autoSelectSubtitleId = updatedSession.externalSubtitles.lastOrNull()?.id,
                mirrors = updatedSession.mirrors,
                headers = updatedSession.headers,
                externalAudios = remaining,
                autoSelectAudioId = playerManager.selectedExternalAudioId?.takeUnless { it == audioId },
                mediaTitle = updatedSession.title,
                preserveSession = true
            )
        }
    }

    fun clearExternalAudioError() {
        _uiState.update { it.copy(externalAudioError = null) }
    }

    fun adjustSubtitleOffset(deltaMs: Long) {
        val currentSession = _uiState.value.activeSession ?: return
        val newOffset = AudioDelayMath.clampDelayMs(currentSession.subtitleOffsetMs + deltaMs)
        applySubtitleOffset(currentSession, newOffset)
    }

    fun setSubtitleOffset(offsetMs: Long) {
        val currentSession = _uiState.value.activeSession ?: return
        applySubtitleOffset(currentSession, AudioDelayMath.clampDelayMs(offsetMs))
    }

    fun resetSubtitleOffset() {
        val currentSession = _uiState.value.activeSession ?: return
        if (currentSession.subtitleOffsetMs == 0L) return
        applySubtitleOffset(currentSession, 0L)
    }

    private fun applySubtitleOffset(session: ActiveMediaSession, newOffsetMs: Long) {
        viewModelScope.launch {
            if (_uiState.value.activeSession !== session) return@launch
            val updatedSession = session.copy(subtitleOffsetMs = newOffsetMs)
            _uiState.update { it.copy(activeSession = updatedSession) }

            if (updatedSession.externalSubtitles.isEmpty()) {
                // Embedded subtitle (MKV VobSub/PGS/SRT/ASS, MP4, HLS): shift directly in SampleStream with zero reload!
                playerManager.setEmbeddedSubtitleDelayMs(newOffsetMs, realignPlayback = true)
            } else {
                val resolvedPairs = updatedSession.externalSubtitles.map { sub ->
                    sub to subtitleHelper.resolvePlayableSubtitleUri(sub, newOffsetMs)
                }
                // A remote file can finish after another adjustment, a seek or a new film.
                if (_uiState.value.activeSession !== updatedSession) return@launch
                playerManager.setEmbeddedSubtitleDelayMs(newOffsetMs, realignPlayback = false)
                playerManager.loadMedia(
                    mediaUri = updatedSession.sourceUri,
                    format = updatedSession.format,
                    externalSubtitles = resolvedPairs,
                    startPositionMs = playerManager.player.currentPosition.coerceAtLeast(0L),
                    autoPlay = playerManager.player.playWhenReady,
                    autoSelectSubtitleId = updatedSession.externalSubtitles.lastOrNull()?.id,
                    mirrors = updatedSession.mirrors,
                    headers = updatedSession.headers,
                    externalAudios = updatedSession.externalAudios,
                    autoSelectAudioId = playerManager.selectedExternalAudioId,
                    mediaTitle = updatedSession.title,
                    preserveSession = true
                )
            }
            historyRepo.saveSyncOffsets(
                sourceUri = updatedSession.sourceUri,
                subtitleOffsetMs = newOffsetMs,
                audioDelayMs = playbackState.value.audioDelayMs
            )
        }
    }

    fun setAutoSyncEnabled(enabled: Boolean) {
        playerManager.setAutoSyncEnabled(enabled)
        viewModelScope.launch {
            prefsRepo.updateAutoSyncEnabled(enabled)
        }
        _uiState.update {
            it.copy(
                toastMessage = if (enabled) {
                    "Auto-Sync Detector enabled"
                } else {
                    "Auto-Sync Detector turned off"
                }
            )
        }
    }

    fun recordSubtitleCueState(hasActiveCues: Boolean) {
        playerManager.recordSubtitleCueState(hasActiveCues)
    }

    fun triggerAutoSyncScan() {
        playerManager.triggerAutoSyncScanNow()
    }

    fun applyAutoSyncToAudio(targetDelayMs: Long) {
        val clamped = AudioDelayMath.clampDelayMs(targetDelayMs)
        setAudioDelay(clamped)
        _uiState.update {
            it.copy(toastMessage = "Audio sync applied: ${AudioDelayMath.formatDelayLabel(clamped)}")
        }
    }

    fun applyAutoSyncToSubtitles(targetOffsetMs: Long) {
        val clamped = AudioDelayMath.clampDelayMs(targetOffsetMs)
        setSubtitleOffset(clamped)
        _uiState.update {
            it.copy(toastMessage = "Subtitle sync applied: ${AudioDelayMath.formatDelayLabel(clamped)}")
        }
    }

    fun toggleProgressiveFpsDriftFix() {
        val next = !autoSyncState.value.progressiveFpsDriftActive
        playerManager.setProgressiveFpsDriftCompensation(next)
        _uiState.update {
            it.copy(
                toastMessage = if (next) {
                    "24→23.976 FPS progressive drift tracking enabled"
                } else {
                    "Progressive FPS drift tracking disabled"
                }
            )
        }
    }

    fun applyBluetoothLipSyncPreset() {
        val route = autoSyncState.value.audioOutputRoute
        val presetMs = -(route.typicalLatencyMs.takeIf { it > 0L } ?: 200L)
        applyAutoSyncToAudio(presetMs)
    }

    fun adjustAudioDelay(deltaMs: Long) {
        val next = playerManager.adjustAudioDelayMs(deltaMs)
        persistAudioDelay(next)
    }

    fun setAudioDelay(delayMs: Long) {
        val clamped = AudioDelayMath.clampDelayMs(delayMs)
        playerManager.setAudioDelayMs(clamped)
        persistAudioDelay(clamped)
    }

    private fun persistAudioDelay(delayMs: Long) {
        val session = _uiState.value.activeSession ?: return
        viewModelScope.launch {
            historyRepo.saveSyncOffsets(
                sourceUri = session.sourceUri,
                subtitleOffsetMs = session.subtitleOffsetMs,
                audioDelayMs = delayMs
            )
        }
    }

    fun resetAudioDelay() {
        playerManager.resetAudioDelayMs()
        val session = _uiState.value.activeSession ?: return
        viewModelScope.launch {
            historyRepo.saveSyncOffsets(
                sourceUri = session.sourceUri,
                subtitleOffsetMs = session.subtitleOffsetMs,
                audioDelayMs = 0L
            )
        }
    }

    fun setBackgroundAudioEnabled(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepo.updateBackgroundAudioEnabled(enabled)
        }
        syncBackgroundAudioNotification(forceEnabled = enabled)
        _uiState.update {
            it.copy(
                toastMessage = if (enabled) {
                    "Background Audio ON — plays with screen off"
                } else {
                    "Background Audio OFF"
                }
            )
        }
    }

    fun syncBackgroundAudioNotification(forceEnabled: Boolean? = null) {
        val enabled = forceEnabled ?: backgroundAudioEnabled.value
        val session = _uiState.value.activeSession
        val appCtx = getApplication<Application>()
        if (enabled && session != null && playerManager.hasLoadedMedia()) {
            val subtitle = session.episodeCodeLabel
                ?.let { "${session.seriesTitle ?: session.title} · $it" }
                ?: "Background audio playing"
            MediaPlaybackService.startOrUpdate(
                context = appCtx,
                title = session.title,
                subtitle = subtitle,
                isPlaying = playerManager.player.isPlaying
            )
        } else {
            MediaPlaybackService.stop(appCtx)
        }
    }

    fun retryWithFormat(overrideFormat: StreamFormat) {
        val session = _uiState.value.activeSession ?: return
        if (session.isYouTube) {
            youtubeSessionGeneration++
            _youtubePlaybackState.value = PlayerPlaybackState(isBuffering = true)
            val retry = session.copy(
                sessionGeneration = youtubeSessionGeneration,
                startPositionMs = _youtubeProgressState.value.currentPositionMs
            )
            _uiState.update { it.copy(activeSession = retry) }
            return
        }
        viewModelScope.launch {
            val updated = session.copy(format = overrideFormat)
            _uiState.update { it.copy(activeSession = updated) }
            val resolvedPairs = updated.externalSubtitles.map { sub ->
                sub to subtitleHelper.resolvePlayableSubtitleUri(sub, updated.subtitleOffsetMs)
            }
            playerManager.loadMedia(
                mediaUri = updated.sourceUri,
                format = overrideFormat,
                externalSubtitles = resolvedPairs,
                startPositionMs = playerManager.player.currentPosition.coerceAtLeast(0L),
                autoPlay = true,
                autoSelectSubtitleId = updated.externalSubtitles.lastOrNull()?.id,
                mirrors = updated.mirrors,
                headers = updated.headers,
                externalAudios = updated.externalAudios,
                autoSelectAudioId = playerManager.selectedExternalAudioId,
                mediaTitle = updated.title,
                preserveSession = true
            )
        }
    }

    fun setVolumePercent(percent: Int) {
        val clamped = percent.coerceIn(0, 200)
        playerManager.setVolumePercent(clamped)
        volumePersistJob?.cancel()
        volumePersistJob = viewModelScope.launch {
            delay(250L)
            prefsRepo.updateVolumeBoostPercent(clamped)
        }
    }

    fun selectSubtitleTrack(option: TrackOption) = playerManager.selectSubtitleTrack(option)
    fun disableSubtitles() = playerManager.disableSubtitles()
    fun selectAudioTrack(option: TrackOption) = playerManager.selectAudioTrack(option)
    fun selectVideoTrack(option: TrackOption?) = playerManager.selectVideoTrack(option)

    fun updateSubtitleTextSize(size: SubtitleTextSize) {
        viewModelScope.launch { prefsRepo.updateTextSize(size) }
    }

    fun updateSubtitleColor(color: SubtitleColorPreset) {
        viewModelScope.launch { prefsRepo.updateColorPreset(color) }
    }

    fun updateSubtitleBg(bg: SubtitleBgPreset) {
        viewModelScope.launch { prefsRepo.updateBgPreset(bg) }
    }

    fun updateSubtitlePositionPreset(preset: SubtitlePositionPreset) {
        viewModelScope.launch { prefsRepo.updateSubtitlePositionPreset(preset) }
    }

    fun updateSubtitlePositionXY(xPercent: Int, yPercent: Int) {
        viewModelScope.launch { prefsRepo.updateSubtitlePositionXY(xPercent, yPercent) }
    }

    fun updateSubtitleHorizontalAlign(align: SubtitleHorizontalAlign) {
        viewModelScope.launch { prefsRepo.updateSubtitleHorizontalAlign(align) }
    }

    fun updateSubtitleTextOpacity(percent: Int) {
        viewModelScope.launch { prefsRepo.updateSubtitleTextOpacity(percent) }
    }

    fun updateSubtitleBgOpacity(percent: Int) {
        viewModelScope.launch { prefsRepo.updateSubtitleBgOpacity(percent) }
    }

    fun resetSubtitlePlacementAndOpacity() {
        viewModelScope.launch { prefsRepo.resetSubtitlePlacementAndOpacity() }
    }

    fun cycleAspectRatio() {
        val modes = AspectRatioMode.entries
        val next = modes[(modes.indexOf(aspectRatioMode.value) + 1) % modes.size]
        viewModelScope.launch { prefsRepo.updateAspectRatio(next) }
    }

    fun setAspectRatioMode(mode: AspectRatioMode) {
        viewModelScope.launch { prefsRepo.updateAspectRatio(mode) }
    }

    fun togglePinHistoryItem(item: MediaHistoryEntity) {
        viewModelScope.launch { historyRepo.togglePin(item) }
    }

    fun deleteHistoryItem(item: MediaHistoryEntity) {
        viewModelScope.launch { historyRepo.deleteItem(item.id) }
    }

    fun consumeToast() {
        _uiState.update { it.copy(toastMessage = null) }
    }

    fun pauseAndPersistProgress() {
        playerManager.pause()
        persistCurrentPosition()
    }

    /**
     * Stops playback, persists resume progress, and immediately frees ExoPlayer's Java-heap
     * buffers BEFORE navigating back to HomeScreen so AnimatedContent/HomeScreen never coexist
     * with live video buffers on constrained Android TVs.
     */
    fun exitPlayerAndReleaseBuffers() {
        persistCurrentPosition()
        youtubeCompletionGuard.reset()
        MediaPlaybackService.stop(getApplication())
        playerManager.stopAndTrimBuffers()
    }

    /**
     * Resumes the active media session from HomeScreen, reloading ExoPlayer at its saved position
     * if buffers were trimmed on the previous exit.
     */
    fun resumeActiveSession() {
        val session = _uiState.value.activeSession ?: return
        if (!session.isYouTube && playerManager.hasLoadedMedia()) {
            playerManager.player.play()
            syncBackgroundAudioNotification()
            _navEvents.trySend(CineNavigationEvent.OpenPlayer)
            return
        }
        viewModelScope.launch {
            val resumeMs = if (session.isYouTube) {
                _youtubeProgressState.value.currentPositionMs.takeIf { it > 0L }
            } else {
                playbackProgressState.value.currentPositionMs.takeIf { it > 0L }
            }
            startPlayback(
                title = session.title,
                sourceUri = session.sourceUri,
                format = session.format,
                isLocalFile = session.isLocalFile,
                initialSubtitles = session.externalSubtitles,
                initialExternalAudios = session.externalAudios,
                autoSelectAudioId = playerManager.selectedExternalAudioId,
                resumePositionMs = resumeMs,
                mirrors = session.mirrors,
                headers = session.headers,
                seriesItemId = session.seriesItemId,
                seriesTitle = session.seriesTitle,
                seasonNumber = session.seasonNumber,
                episodeNumber = session.episodeNumber,
                episodeId = session.episodeId,
                episodeCodeLabel = session.episodeCodeLabel,
                posterUrl = session.posterUrl,
                playlistId = session.playlistId,
                youtubeVideoId = session.youtubeVideoId,
                isYouTubeMusic = session.isYouTubeMusic,
                channelOrArtist = session.channelOrArtist,
                resumeSession = true
            )
        }
    }

    fun persistCurrentPosition() {
        val session = _uiState.value.activeSession ?: return
        val progress = if (session.isYouTube) {
            _youtubeProgressState.value
        } else {
            playerManager.syncPlaybackProgress()
            playbackProgressState.value
        }
        if (progress.currentPositionMs > 0L) {
            lastSavedProgressUri = session.sourceUri
            lastSavedProgressMs = progress.currentPositionMs
            viewModelScope.launch {
                historyRepo.saveProgress(
                    sourceUri = session.sourceUri,
                    positionMs = progress.currentPositionMs,
                    durationMs = progress.durationMs
                )
            }
        }
    }

    private fun startProgressPolling() {
        progressPollingJob?.cancel()
        progressPollingJob = viewModelScope.launch {
            var tick = 0
            while (isActive) {
                val session = _uiState.value.activeSession
                val isPlayingOrBuffering = playerManager.player.isPlaying ||
                    playerManager.player.playbackState == androidx.media3.common.Player.STATE_BUFFERING

                if (session != null && isPlayingOrBuffering) {
                    playerManager.syncPlaybackProgress()
                    val progress = playbackProgressState.value
                    updateDualSubtitleCue(progress.currentPositionMs)
                    if (progress.durationMs > 0L && _chapters.value.isEmpty() && !progress.isLiveStream) {
                        _chapters.value = buildDefaultChapters(progress.durationMs)
                    }
                    if (!progress.isLiveStream &&
                        progress.durationMs > 30_000L &&
                        (progress.durationMs - progress.currentPositionMs) in 1L..15_000L &&
                        autoPlayUpNextEnabled.value &&
                        _sleepTimerState.value.mode != SleepTimerMode.END_OF_EPISODE
                    ) {
                        maybeStartUpNextCountdown(forceImmediateOnEnd = false)
                    }
                    tick++
                    if (tick % 2 == 0 && statsForNerdsEnabled.value) {
                        playerManager.syncNetworkStats()
                    }
                    if (tick % 10 == 0 && playbackState.value.isPlaying) {
                        val movedEnough = session.sourceUri != lastSavedProgressUri ||
                            abs(progress.currentPositionMs - lastSavedProgressMs) >= 2_000L
                        if (progress.currentPositionMs > 0L && movedEnough) {
                            lastSavedProgressUri = session.sourceUri
                            lastSavedProgressMs = progress.currentPositionMs
                            historyRepo.saveProgress(
                                sourceUri = session.sourceUri,
                                positionMs = progress.currentPositionMs,
                                durationMs = progress.durationMs
                            )
                        }
                    }
                    delay(500L)
                } else {
                    if (session != null && playerManager.hasLoadedMedia()) {
                        playerManager.syncPlaybackProgress()
                        updateDualSubtitleCue(playbackProgressState.value.currentPositionMs)
                        if (statsForNerdsEnabled.value) {
                            playerManager.syncNetworkStats()
                        }
                    }
                    delay(1_000L)
                }
            }
        }
    }

    // ==================== V1.24: SLEEP TIMER ====================

    fun setSleepTimer(mode: SleepTimerMode) {
        sleepTimerJob?.cancel()
        playerManager.setSleepFadeMultiplier(1.0f)
        if (mode == SleepTimerMode.OFF) {
            _sleepTimerState.value = SleepTimerUiState()
            _uiState.update { it.copy(toastMessage = "Sleep Timer turned off") }
            return
        }
        if (mode == SleepTimerMode.END_OF_EPISODE) {
            _sleepTimerState.value = SleepTimerUiState(mode = mode, remainingMs = 0L, isFadingOut = false)
            _uiState.update { it.copy(toastMessage = "Sleep Timer set to End of Episode") }
            return
        }
        val totalMs = mode.minutes * 60_000L
        _sleepTimerState.value = SleepTimerUiState(mode = mode, remainingMs = totalMs, isFadingOut = false)
        _uiState.update { it.copy(toastMessage = "Sleep Timer set for ${mode.minutes} minutes") }
        sleepTimerJob = viewModelScope.launch {
            var remaining = totalMs
            while (isActive && remaining > 0L) {
                delay(1_000L)
                remaining = (remaining - 1_000L).coerceAtLeast(0L)
                val fading = remaining in 1L..5_000L
                if (fading) {
                    playerManager.setSleepFadeMultiplier(remaining / 5_000f)
                }
                _sleepTimerState.value = SleepTimerUiState(
                    mode = mode,
                    remainingMs = remaining,
                    isFadingOut = fading
                )
            }
            if (isActive) {
                playerManager.pause()
                playerManager.setSleepFadeMultiplier(1.0f)
                persistCurrentPosition()
                _sleepTimerState.value = SleepTimerUiState()
                _uiState.update { it.copy(toastMessage = "Sleep Timer paused playback") }
            }
        }
    }

    fun cancelSleepTimer(silent: Boolean = false) {
        sleepTimerJob?.cancel()
        playerManager.setSleepFadeMultiplier(1.0f)
        _sleepTimerState.value = SleepTimerUiState()
        if (!silent) {
            _uiState.update { it.copy(toastMessage = "Sleep Timer cancelled") }
        }
    }

    // ==================== V1.24: UP-NEXT COUNTDOWN ====================

    private fun maybeStartUpNextCountdown(forceImmediateOnEnd: Boolean): Boolean {
        if (_upNextCountdown.value != null) return true
        val session = _uiState.value.activeSession ?: return false
        val seriesId = session.seriesItemId ?: return false
        val series = _jsonPlaylistState.value.allItems.firstOrNull { it.id == seriesId } ?: return false
        val nextEp = series.findNextEpisode(session.episodeId) ?: return false
        if (!forceImmediateOnEnd && dismissedUpNextEpisodeId == nextEp.id) return false

        // Pre-warm the upcoming episode's CDN origin, HLS/DASH manifest, and external audio URLs
        // during the 10-second Up-Next countdown so playback begins near-instantly on transition.
        StreamingNetworkEngine.prewarmMediaManifest(
            mediaUrl = nextEp.url,
            okHttpClient = playerManager.okHttpClient,
            headers = nextEp.headers
        )
        nextEp.externalAudios.forEach { spec ->
            StreamingNetworkEngine.prewarmMediaManifest(
                mediaUrl = spec.url,
                okHttpClient = playerManager.okHttpClient,
                headers = nextEp.headers
            )
        }

        val totalSecs = 10
        _upNextCountdown.value = UpNextCountdownState(
            series = series,
            nextEpisode = nextEp,
            secondsRemaining = totalSecs,
            totalSeconds = totalSecs
        )
        upNextCountdownJob?.cancel()
        upNextCountdownJob = viewModelScope.launch {
            var secs = totalSecs
            while (isActive && secs > 0) {
                delay(1_000L)
                secs--
                _upNextCountdown.update { cur -> cur?.copy(secondsRemaining = secs) }
            }
            if (isActive && _upNextCountdown.value != null) {
                val pending = _upNextCountdown.value
                _upNextCountdown.value = null
                if (pending != null) {
                    playSeriesEpisode(pending.series, pending.nextEpisode)
                }
            }
        }
        return true
    }

    fun playUpNextNow() {
        val pending = _upNextCountdown.value
        upNextCountdownJob?.cancel()
        _upNextCountdown.value = null
        if (pending != null) {
            playSeriesEpisode(pending.series, pending.nextEpisode)
        } else {
            playNextEpisode()
        }
    }

    fun dismissUpNextCountdown(rememberDismissal: Boolean = true) {
        if (rememberDismissal) {
            dismissedUpNextEpisodeId = _upNextCountdown.value?.nextEpisode?.id
        }
        upNextCountdownJob?.cancel()
        _upNextCountdown.value = null
    }

    fun setAutoPlayUpNextEnabled(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.updateAutoPlayUpNextEnabled(enabled) }
    }

    // ==================== V1.24: NIGHT MODE, LANGUAGES, SKIP, 2X HOLD ====================

    fun setNightModeAudioEnabled(enabled: Boolean) {
        playerManager.setNightModeAudio(enabled)
        viewModelScope.launch { prefsRepo.updateNightModeAudioEnabled(enabled) }
        _uiState.update {
            it.copy(
                toastMessage = if (enabled) {
                    "Night Mode ON — Dialogue Boost & Dynamic Limiter active"
                } else {
                    "Night Mode OFF"
                }
            )
        }
    }

    fun setPreferredAudioLanguage(langCode: String) {
        viewModelScope.launch { prefsRepo.updatePreferredAudioLanguage(langCode) }
        playerManager.applyPreferredLanguages(langCode, preferredSubtitleLanguage.value)
        _uiState.update { it.copy(toastMessage = "Default audio language updated") }
    }

    fun setPreferredSubtitleLanguage(langCode: String) {
        viewModelScope.launch { prefsRepo.updatePreferredSubtitleLanguage(langCode) }
        playerManager.applyPreferredLanguages(preferredAudioLanguage.value, langCode)
        _uiState.update { it.copy(toastMessage = "Default subtitle language updated") }
    }

    fun setSeekIntervalSeconds(seconds: Int) {
        val clamped = seconds.coerceIn(5, 30)
        viewModelScope.launch { prefsRepo.updateSeekIntervalSeconds(clamped) }
        _uiState.update { it.copy(toastMessage = "Skip interval set to ${clamped}s") }
    }

    fun setTemporaryFastForward(active: Boolean) {
        playerManager.setTemporarySpeed(if (active) 2.0f else null)
    }

    fun unfreezeVideo() {
        playerManager.manualUnfreezeVideo()
    }

    fun setVideoSurfaceBackgrounded(backgrounded: Boolean) {
        playerManager.setVideoSurfaceBackgrounded(backgrounded)
    }

    fun notifyVideoSurfaceTransition() {
        playerManager.notifyVideoSurfaceTransition()
    }

    fun switchVideoSurfaceBackendSafely(onSurfaceBackendCommit: () -> Unit) {
        playerManager.switchVideoSurfaceBackendSafely(onSurfaceBackendCommit)
    }

    // ==================== V1.24: A-B LOOP & CHAPTER MARKERS ====================

    fun setAbLoopPointA() {
        val pos = playerManager.player.currentPosition.coerceAtLeast(0L)
        _abLoopState.value = AbLoopState(startMs = pos, endMs = null)
        playerManager.setAbLoopBounds(pos, null)
        _uiState.update { it.copy(toastMessage = "A-B Loop point A set") }
    }

    fun setAbLoopPointB() {
        val cur = _abLoopState.value
        val pos = playerManager.player.currentPosition.coerceAtLeast(0L)
        val start = cur.startMs ?: (pos - 10_000L).coerceAtLeast(0L)
        if (pos <= start + 500L) {
            _uiState.update { it.copy(toastMessage = "Point B must be after Point A") }
            return
        }
        _abLoopState.value = AbLoopState(startMs = start, endMs = pos)
        playerManager.setAbLoopBounds(start, pos)
        _uiState.update { it.copy(toastMessage = "A-B Loop active") }
    }

    fun clearAbLoop(silent: Boolean = false) {
        _abLoopState.value = AbLoopState()
        playerManager.setAbLoopBounds(null, null)
        if (!silent) {
            _uiState.update { it.copy(toastMessage = "A-B Loop cleared") }
        }
    }

    private fun buildDefaultChapters(durationMs: Long): List<ChapterMarker> {
        if (durationMs < 180_000L) return emptyList()
        val count = when {
            durationMs >= 5_400_000L -> 8 // >= 90m movie
            durationMs >= 2_400_000L -> 6 // >= 40m episode
            else -> 4
        }
        val step = durationMs / count
        return (0 until count).map { idx ->
            val label = when (idx) {
                0 -> "Start"
                count - 1 -> "Finale"
                else -> "Part ${idx + 1}"
            }
            ChapterMarker(title = label, startMs = idx * step)
        }
    }

    fun jumpToChapter(chapter: ChapterMarker) {
        playerManager.seekTo(chapter.startMs)
        _uiState.update { it.copy(toastMessage = "Chapter: ${chapter.title}") }
    }

    fun jumpNextChapter() {
        val list = _chapters.value
        if (list.isEmpty()) {
            playerManager.seekBy(seekIntervalSeconds.value * 1_000L)
            return
        }
        val pos = playerManager.player.currentPosition.coerceAtLeast(0L)
        val next = list.firstOrNull { it.startMs > pos + 2_000L } ?: list.last()
        jumpToChapter(next)
    }

    fun jumpPreviousChapter() {
        val list = _chapters.value
        if (list.isEmpty()) {
            playerManager.seekBy(-seekIntervalSeconds.value * 1_000L)
            return
        }
        val pos = playerManager.player.currentPosition.coerceAtLeast(0L)
        val prev = list.lastOrNull { it.startMs < pos - 3_000L } ?: list.first()
        jumpToChapter(prev)
    }

    // ==================== V1.24: GLOBAL SEARCH & FAVORITES / WATCHLIST ====================

    fun updateGlobalSearchQuery(query: String) {
        _globalSearchQuery.value = query
    }

    fun isFavorited(mediaKey: String): Boolean {
        return favorites.value.any { it.mediaKey == mediaKey }
    }

    fun toggleFavoriteActiveSession() {
        val session = _uiState.value.activeSession ?: return
        val mediaKey = session.seriesItemId ?: session.sourceUri
        val title = session.seriesTitle ?: session.title
        val type = if (session.seriesItemId != null) "SERIES" else "STREAM_URL"
        toggleFavorite(
            mediaKey = mediaKey,
            title = title,
            sourceUri = session.sourceUri,
            itemType = type,
            format = session.format,
            posterUrl = session.posterUrl,
            subtitleUrl = session.externalSubtitles.lastOrNull()?.uri
        )
    }

    fun toggleFavoriteM3uEntry(entry: M3uEntry) {
        toggleFavorite(
            mediaKey = entry.url,
            title = entry.title,
            sourceUri = entry.url,
            itemType = "M3U_CHANNEL",
            format = entry.format,
            posterUrl = entry.tvgLogo,
            groupTitle = entry.groupTitle
        )
    }

    fun toggleFavoriteJsonItem(item: JsonPlaylistItem) {
        val uri = when {
            item.isCollection -> item.orderedCollectionMovies().firstOrNull()?.url.orEmpty()
            item.isSeries -> item.seasons.firstOrNull()?.episodes?.firstOrNull()?.url.orEmpty()
            else -> item.url
        }
        val itemType = when {
            item.isCollection -> "COLLECTION"
            item.isSeries -> "SERIES"
            else -> "MOVIE"
        }
        toggleFavorite(
            mediaKey = item.id,
            title = item.title,
            sourceUri = uri,
            itemType = itemType,
            format = item.format,
            posterUrl = item.imageUrl,
            imdbId = item.imdbId,
            imdbRating = item.imdbRating,
            releaseYear = item.releaseYear,
            groupTitle = item.groupTitle,
            subtitleUrl = item.subtitleUrl
        )
    }

    fun toggleFavorite(
        mediaKey: String,
        title: String,
        sourceUri: String,
        itemType: String,
        format: StreamFormat = StreamFormat.AUTO,
        posterUrl: String? = null,
        imdbId: String? = null,
        imdbRating: String? = null,
        releaseYear: String? = null,
        groupTitle: String? = null,
        subtitleUrl: String? = null
    ) {
        viewModelScope.launch {
            val added = favoriteRepo.toggleFavorite(
                FavoriteItemEntity(
                    mediaKey = mediaKey,
                    title = title,
                    sourceUri = sourceUri,
                    itemType = itemType,
                    formatName = format.name,
                    posterUrl = posterUrl,
                    imdbId = imdbId,
                    imdbRating = imdbRating,
                    releaseYear = releaseYear,
                    groupTitle = groupTitle,
                    subtitleUrl = subtitleUrl
                )
            )
            _uiState.update {
                it.copy(
                    toastMessage = if (added) "Added \"$title\" to My Watchlist" else "Removed \"$title\" from My Watchlist"
                )
            }
        }
    }

    fun playFavoriteItem(fav: FavoriteItemEntity) {
        val matchingJson = _jsonPlaylistState.value.allItems.firstOrNull {
            it.id == fav.mediaKey || (!it.isSeries && !it.isCollection && it.url == fav.sourceUri)
        }
        if (matchingJson != null) {
            playJsonPlaylistItem(matchingJson)
            return
        }
        val fmt = StreamFormat.entries.firstOrNull { it.name == fav.formatName } ?: StreamFormat.AUTO
        viewModelScope.launch {
            val subs = fav.subtitleUrl?.takeIf { it.isNotBlank() }?.let {
                listOf(subtitleHelper.buildFromRemoteUrl(it))
            }.orEmpty()
            startPlayback(
                title = fav.title,
                sourceUri = fav.sourceUri,
                format = fmt,
                isLocalFile = fav.sourceUri.startsWith("file://") || fav.sourceUri.startsWith("content://"),
                initialSubtitles = subs,
                posterUrl = fav.posterUrl
            )
        }
    }

    fun openGlobalSearchResult(result: GlobalSearchResult) {
        _globalSearchQuery.value = ""
        when {
            result.jsonItem != null -> playJsonPlaylistItem(result.jsonItem)
            result.m3uEntry != null -> playM3uEntry(result.m3uEntry)
            else -> {
                viewModelScope.launch {
                    val isLocal = result.sourceUri.startsWith("file://") || result.sourceUri.startsWith("content://")
                    startPlayback(
                        title = result.title,
                        sourceUri = result.sourceUri,
                        format = result.format,
                        isLocalFile = isLocal,
                        initialSubtitles = emptyList(),
                        posterUrl = result.posterUrl
                    )
                }
            }
        }
    }

    // ==================== V1.24: LIVE TV EPG & CHANNEL ZAPPING ====================

    fun loadEpgFromUrl(url: String, silent: Boolean = false) {
        val trimmed = url.trim()
        if (!trimmed.startsWith("http://", true) && !trimmed.startsWith("https://", true)) {
            if (!silent) {
                _epgState.update { it.copy(errorMessage = "Enter a valid http:// or https:// XMLTV EPG URL") }
            }
            return
        }
        epgLoadJob?.cancel()
        epgLoadJob = viewModelScope.launch {
            _epgState.update { current ->
                if (current.epgUrl == trimmed) current.copy(isLoading = true, errorMessage = null)
                else EpgUiState(epgUrl = trimmed, isLoading = true)
            }
            prefsRepo.updateEpgUrl(trimmed)
            val result = xmltvEpgParser.fetchAndParse(trimmed)
            result.onFailure { err ->
                val msg = err.localizedMessage ?: "Failed to load XMLTV EPG"
                _epgState.update { it.copy(isLoading = false, errorMessage = msg) }
                if (!silent) {
                    _uiState.update { it.copy(toastMessage = "EPG load failed: $msg") }
                }
            }.onSuccess { guide ->
                val totalPrograms = guide.programCount
                _epgState.update {
                    it.copy(
                        isLoading = false,
                        programsByChannel = guide.byChannel,
                        loadedProgramCount = totalPrograms,
                        errorMessage = null
                    )
                }
                if (!silent) {
                    val count = getApplication<Application>().resources.getQuantityString(R.plurals.epg_programs, totalPrograms, totalPrograms)
                    _uiState.update { it.copy(toastMessage = "Loaded EPG guide ($count)") }
                }
            }
        }
    }

    fun resolveEpgForChannel(entry: M3uEntry, nowMs: Long = System.currentTimeMillis()): ChannelEpgNowNext? {
        val epg = _epgState.value
        if (epg.programsByChannel.isEmpty()) return null
        return XmltvEpgParser.resolveNowNext(
            epgIndex = epg.programsByChannel,
            entry = entry,
            nowMs = nowMs
        )
    }

    fun zapM3uChannel(delta: Int) {
        val entries = _uiState.value.m3uEntries
        if (entries.size < 2) return
        val currentIdx = entries.indexOfFirst { it.id == _uiState.value.activeM3uEntryId }.coerceAtLeast(0)
        val nextIdx = (currentIdx + delta + entries.size) % entries.size
        val nextEntry = entries[nextIdx]
        playM3uEntry(nextEntry)
        val epgInfo = resolveEpgForChannel(nextEntry)
        _channelZapBanner.value = ChannelZapBannerState(
            channelNumber = nextIdx + 1,
            totalChannels = entries.size,
            channelTitle = nextEntry.title,
            groupTitle = nextEntry.groupTitle,
            epgNowNext = epgInfo
        )
        channelZapBannerJob?.cancel()
        channelZapBannerJob = viewModelScope.launch {
            delay(4_500L)
            _channelZapBanner.value = null
        }
    }

    // ==================== V1.24: DUAL SUBTITLES ====================

    fun loadSecondarySubtitleFromUri(uri: Uri) {
        viewModelScope.launch {
            _secondarySubtitleState.update { it.copy(isLoading = true) }
            val name = subtitleHelper.resolveDisplayName(uri)
            val track = SecondarySubtitleEngine.loadTrack(
                context = getApplication(),
                okHttpClient = playerManager.okHttpClient,
                uriString = uri.toString(),
                label = name
            )
            if (track == null) {
                _secondarySubtitleState.update { it.copy(isLoading = false) }
                _uiState.update { it.copy(toastMessage = "Could not parse secondary subtitle (.srt / .vtt)") }
            } else {
                _secondarySubtitleState.value = SecondarySubtitleUiState(
                    activeTrack = track,
                    currentText = SecondarySubtitleEngine.findActiveCueText(
                        track.cues,
                        playerManager.player.currentPosition
                    ),
                    isLoading = false
                )
                _uiState.update { it.copy(toastMessage = "Dual subtitle loaded: ${track.label}") }
            }
        }
    }

    fun loadSecondarySubtitleFromUrl(url: String) {
        val trimmed = url.trim()
        if (!MediaFormatDetector.isValidMediaLink(trimmed)) {
            _uiState.update { it.copy(toastMessage = "Enter a valid http:// or https:// subtitle URL") }
            return
        }
        viewModelScope.launch {
            _secondarySubtitleState.update { it.copy(isLoading = true) }
            val label = MediaFormatDetector.inferTitle(trimmed)
            val track = SecondarySubtitleEngine.loadTrack(
                context = getApplication(),
                okHttpClient = playerManager.okHttpClient,
                uriString = trimmed,
                label = label
            )
            if (track == null) {
                _secondarySubtitleState.update { it.copy(isLoading = false) }
                _uiState.update { it.copy(toastMessage = "Failed to load dual subtitle URL") }
            } else {
                _secondarySubtitleState.value = SecondarySubtitleUiState(
                    activeTrack = track,
                    currentText = SecondarySubtitleEngine.findActiveCueText(
                        track.cues,
                        playerManager.player.currentPosition
                    ),
                    isLoading = false
                )
                _uiState.update { it.copy(toastMessage = "Dual subtitle loaded (${track.label})") }
            }
        }
    }

    fun clearSecondarySubtitle() {
        _secondarySubtitleState.value = SecondarySubtitleUiState()
    }

    private fun updateDualSubtitleCue(positionMs: Long) {
        val track = _secondarySubtitleState.value.activeTrack ?: return
        val text = SecondarySubtitleEngine.findActiveCueText(track.cues, positionMs)
        if (text != _secondarySubtitleState.value.currentText) {
            _secondarySubtitleState.update { it.copy(currentText = text) }
        }
    }

    // ==================== V1.24: OFFLINE DOWNLOADS (MOBILE) ====================

    fun startOfflineDownloadForActiveSession() {
        val session = _uiState.value.activeSession ?: return
        if (session.isYouTube) {
            _uiState.update { it.copy(toastMessage = "Offline downloads are disabled for YouTube content.") }
            return
        }
        if (session.isLocalFile) {
            _uiState.update { it.copy(toastMessage = "Already playing from local storage") }
            return
        }
        val orderedMirrors = CdnMirrorResolver.orderActiveMirrorFirst(
            primaryUrl = session.sourceUri,
            activeUrl = playerManager.getActiveResolvedUrl(),
            itemMirrors = playerManager.getActiveCandidateUrls() + session.mirrors
        )
        val activeStartUrl = orderedMirrors.firstOrNull() ?: session.sourceUri.trim()
        val backupMirrors = orderedMirrors.drop(1)

        val existing = offlineDownloads.value.firstOrNull { dl ->
            orderedMirrors.any { candidate -> dl.sourceUrl.equals(candidate, ignoreCase = true) }
        }
        if (existing != null) {
            if (existing.status == OfflineDownloadManager.STATUS_DOWNLOADING ||
                existing.status == OfflineDownloadManager.STATUS_QUEUED
            ) {
                _uiState.update {
                    it.copy(toastMessage = "Downloading \"${session.title}\" (${existing.progressPercent}%)")
                }
                return
            }
            if (existing.status == OfflineDownloadManager.STATUS_PAUSED ||
                existing.status == OfflineDownloadManager.STATUS_FAILED
            ) {
                resumeOfflineDownload(existing.id, session.headers, orderedMirrors)
                return
            }
            if (existing.status == OfflineDownloadManager.STATUS_COMPLETED &&
                existing.localFilePath.isNotBlank() && File(existing.localFilePath).exists()
            ) {
                _uiState.update { it.copy(toastMessage = "Already saved for offline playback") }
                return
            }
        }
        val durationMs = runCatching { playerManager.player.duration.takeIf { it > 0L } ?: 0L }.getOrDefault(0L)
        val pState = playerManager.state.value
        val activeExternalAudioId = pState.audioTracks
            .firstOrNull { it.isExternal && it.isSelected }
            ?.externalAudioId
        val activeDelayMs = pState.audioDelayMs
        val externalCandidates = session.externalAudios.map { ext ->
            val matchedTrack = pState.audioTracks.firstOrNull { it.externalAudioId == ext.id }
            val isSelected = ext.id == activeExternalAudioId ||
                (activeExternalAudioId == null && pState.isExternalAudioActive && session.externalAudios.size == 1)
            DownloadExternalAudioCandidate(
                id = ext.id,
                url = ext.url,
                label = ext.label,
                language = matchedTrack?.language,
                formatBadge = ext.formatBadge,
                isHls = ext.isHls,
                delayMs = if (isSelected) activeDelayMs else 0L,
                isCurrentlyActive = isSelected
            )
        }
        val resolvedFormat = CdnMirrorResolver.resolveMirrorStreamFormat(
            targetUrl = activeStartUrl,
            fallbackFormat = session.format,
            isFailoverSwitch = !activeStartUrl.equals(session.sourceUri.trim(), ignoreCase = true)
        )
        requestDownloadWithOptionalQualityCheck(
            title = session.title,
            url = activeStartUrl,
            format = resolvedFormat,
            posterUrl = session.posterUrl,
            headers = session.headers,
            durationMs = durationMs,
            externalAudios = externalCandidates,
            mirrorUrls = backupMirrors
        )
    }

    fun startOfflineDownload(
        title: String,
        url: String,
        format: StreamFormat = StreamFormat.AUTO,
        posterUrl: String? = null,
        headers: Map<String, String> = emptyMap(),
        externalAudios: List<DownloadExternalAudioCandidate> = emptyList(),
        mirrorUrls: List<String> = emptyList()
    ) {
        val orderedMirrors = CdnMirrorResolver.buildCandidateUrls(
            primaryUrl = url,
            itemMirrors = mirrorUrls
        )
        val existing = offlineDownloads.value.firstOrNull { dl ->
            orderedMirrors.any { candidate -> dl.sourceUrl.equals(candidate, ignoreCase = true) }
        }
        if (existing != null &&
            (existing.status == OfflineDownloadManager.STATUS_PAUSED ||
                existing.status == OfflineDownloadManager.STATUS_FAILED)
        ) {
            resumeOfflineDownload(existing.id, headers, orderedMirrors)
            return
        }
        requestDownloadWithOptionalQualityCheck(
            title = title,
            url = url,
            format = format,
            posterUrl = posterUrl,
            headers = headers,
            durationMs = 0L,
            externalAudios = externalAudios,
            mirrorUrls = mirrorUrls
        )
    }

    private fun requestDownloadWithOptionalQualityCheck(
        title: String,
        url: String,
        format: StreamFormat,
        posterUrl: String?,
        headers: Map<String, String>,
        durationMs: Long,
        externalAudios: List<DownloadExternalAudioCandidate> = emptyList(),
        mirrorUrls: List<String> = emptyList()
    ) {
        val trimmedUrl = url.trim()
        val pathLower = trimmedUrl.substringBefore('?').substringBefore('#').lowercase()
        val isKnownProgressiveExt = pathLower.endsWith(".mp4") ||
            pathLower.endsWith(".mkv") ||
            pathLower.endsWith(".webm") ||
            pathLower.endsWith(".avi") ||
            pathLower.endsWith(".mov") ||
            pathLower.endsWith(".m4v") ||
            pathLower.endsWith(".ts") ||
            pathLower.endsWith(".mp3") ||
            pathLower.endsWith(".ac3") ||
            pathLower.endsWith(".eac3") ||
            pathLower.endsWith(".flac") ||
            pathLower.endsWith(".m4a") ||
            pathLower.endsWith(".ogg") ||
            pathLower.endsWith(".wav")
        val activeSessionMatches = _uiState.value.activeSession?.sourceUri?.trim()
            .equals(trimmedUrl, ignoreCase = true) ||
            playerManager.getActiveResolvedUrl()?.trim().equals(trimmedUrl, ignoreCase = true)
        val pState = playerManager.state.value
        val activeHasMultipleTracks = activeSessionMatches &&
            (pState.videoTracks.size >= 2 || pState.audioTracks.size >= 2)
        val hasLoadedExternalAudio = externalAudios.isNotEmpty()
        val anyMirrorLooksHls = mirrorUrls.any {
            it.contains(".m3u8", ignoreCase = true) || it.contains("format=m3u8", ignoreCase = true)
        }
        val isHlsCandidate = format == StreamFormat.HLS ||
            format == StreamFormat.M3U8 ||
            trimmedUrl.contains(".m3u8", ignoreCase = true) ||
            anyMirrorLooksHls ||
            (format == StreamFormat.AUTO && !isKnownProgressiveExt) ||
            activeHasMultipleTracks ||
            hasLoadedExternalAudio

        if (!isHlsCandidate) {
            offlineDownloadManager.enqueueDownload(
                title = title,
                sourceUrl = trimmedUrl,
                format = format,
                posterUrl = posterUrl,
                headers = headers,
                mirrorUrls = mirrorUrls
            )
            _uiState.update { it.copy(toastMessage = "Downloading \"$title\" for offline playback") }
            return
        }

        qualityProbeJob?.cancel()
        _downloadQualityPickerState.value = DownloadQualityPickerState(
            isOpen = true,
            isLoading = true,
            title = title,
            sourceUrl = trimmedUrl,
            format = format,
            posterUrl = posterUrl,
            headers = headers,
            mirrorUrls = mirrorUrls,
            options = emptyList()
        )
        qualityProbeJob = viewModelScope.launch {
            val options = offlineDownloadManager.inspectDownloadOptions(
                sourceUrl = trimmedUrl,
                format = format,
                headers = headers,
                durationMs = durationMs,
                externalAudios = externalAudios,
                mirrorUrls = mirrorUrls
            )
            // Only proceed if user hasn't dismissed the sheet while probing
            if (!_downloadQualityPickerState.value.isOpen) return@launch
            if (options.size >= 2) {
                _downloadQualityPickerState.update {
                    it.copy(isLoading = false, options = options)
                }
            } else {
                _downloadQualityPickerState.value = DownloadQualityPickerState()
                offlineDownloadManager.enqueueDownload(
                    title = title,
                    sourceUrl = trimmedUrl,
                    format = format,
                    posterUrl = posterUrl,
                    headers = headers,
                    selectedQuality = options.firstOrNull(),
                    mirrorUrls = mirrorUrls
                )
                _uiState.update { it.copy(toastMessage = "Downloading \"$title\" for offline playback") }
            }
        }
    }

    fun confirmDownloadQuality(option: DownloadQualityOption) {
        val state = _downloadQualityPickerState.value
        if (!state.isOpen || state.sourceUrl.isBlank()) return
        qualityProbeJob?.cancel()
        _downloadQualityPickerState.value = DownloadQualityPickerState()
        offlineDownloadManager.enqueueDownload(
            title = state.title,
            sourceUrl = state.sourceUrl,
            format = state.format,
            posterUrl = state.posterUrl,
            headers = state.headers,
            selectedQuality = option,
            mirrorUrls = state.mirrorUrls
        )
        _uiState.update {
            it.copy(toastMessage = "Downloading \"${state.title}\" (${option.label})")
        }
    }

    fun dismissDownloadQualityPicker() {
        qualityProbeJob?.cancel()
        _downloadQualityPickerState.value = DownloadQualityPickerState()
    }

    fun pauseOfflineDownload(downloadId: Long) {
        offlineDownloadManager.pauseDownload(downloadId)
        _uiState.update { it.copy(toastMessage = "Download paused — progress saved") }
    }

    fun resumeOfflineDownload(
        downloadId: Long,
        headers: Map<String, String> = emptyMap(),
        mirrorUrls: List<String> = emptyList()
    ) {
        offlineDownloadManager.resumeDownload(downloadId, headers, mirrorUrls)
        _uiState.update { it.copy(toastMessage = "Resuming download from saved progress") }
    }

    fun downloadNetworkBrowserItem(item: NetworkBrowserItem) {
        if (item.isFolder || item.playbackUrl.isBlank()) return
        startOfflineDownload(
            title = item.name,
            url = item.playbackUrl,
            format = item.format,
            posterUrl = item.posterUrl,
            headers = item.requestHeaders
        )
    }

    fun cancelOfflineDownload(downloadId: Long) {
        offlineDownloadManager.cancelDownload(downloadId)
        _uiState.update { it.copy(toastMessage = "Download cancelled") }
    }

    fun deleteOfflineDownload(downloadId: Long) {
        offlineDownloadManager.deleteDownload(downloadId)
        _uiState.update { it.copy(toastMessage = "Offline file deleted") }
    }

    fun playOfflineDownload(entity: OfflineDownloadEntity) {
        if (entity.status != OfflineDownloadManager.STATUS_COMPLETED || entity.localFilePath.isBlank()) {
            _uiState.update { it.copy(toastMessage = "Download is not completed yet") }
            return
        }
        val localFile = File(entity.localFilePath)
        if (!localFile.exists()) {
            _uiState.update { it.copy(toastMessage = "Offline file missing — please re-download") }
            return
        }
        val fmt = if (localFile.extension.equals("m3u8", ignoreCase = true)) {
            StreamFormat.HLS
        } else {
            StreamFormat.entries.firstOrNull { it.name == entity.formatName } ?: StreamFormat.AUTO
        }
        val sidecar = OfflineDownloadManager.readOfflineSidecarAudio(localFile.absolutePath)
        val offlineExternalAudios = if (sidecar != null && localFile.parentFile != null) {
            val audioFile = File(localFile.parentFile, sidecar.relativePath)
            if (audioFile.exists()) {
                listOf(
                    ExternalAudioTrack(
                        id = sidecar.id,
                        url = Uri.fromFile(audioFile).toString(),
                        label = sidecar.label,
                        language = sidecar.language,
                        formatBadge = sidecar.formatBadge,
                        isHls = sidecar.isHls,
                        isDash = false
                    )
                )
            } else {
                emptyList()
            }
        } else {
            emptyList()
        }
        viewModelScope.launch {
            startPlayback(
                title = entity.title,
                sourceUri = Uri.fromFile(localFile).toString(),
                format = fmt,
                isLocalFile = true,
                initialSubtitles = emptyList(),
                initialExternalAudios = offlineExternalAudios,
                autoSelectAudioId = offlineExternalAudios.firstOrNull()?.id,
                initialAudioDelayMs = sidecar?.delayMs,
                posterUrl = entity.posterUrl
            )
        }
    }

    // ==================== V1.24–V1.32: MULTI-ACCOUNT WEBDAV & JELLYFIN ====================

    fun addNetworkServer(
        name: String,
        serverType: String,
        baseUrl: String,
        username: String,
        secret: String,
        region: String = "auto",
        bucketName: String = "",
        pathStyle: Boolean = true
    ) {
        val cleanUrl = LocalNetworkClient.normalizeBaseUrl(baseUrl)
        if (cleanUrl.isBlank()) {
            _localNetworkState.update {
                it.copy(errorMessage = "Enter a valid http:// or https:// server URL (e.g. https://t3.storage.dev)")
            }
            return
        }
        val cleanUser = username.trim()
        val cleanRegion = if (serverType.equals(LocalNetworkClient.TYPE_S3, ignoreCase = true)) {
            S3Client.normalizeRegion(region)
        } else {
            region.trim().ifEmpty { "auto" }
        }
        val cleanBucket = bucketName.trim().trim('/')
        val hostFallback = cleanUrl.substringAfter("://").substringBefore("/")
        val displayName = name.trim().ifBlank {
            when {
                serverType.equals(LocalNetworkClient.TYPE_S3, ignoreCase = true) && cleanBucket.isNotBlank() ->
                    "$hostFallback ($cleanBucket)"
                cleanUser.isNotBlank() -> "$hostFallback ($cleanUser)"
                else -> hostFallback
            }
        }
        viewModelScope.launch {
            val entity = NetworkServerEntity(
                name = displayName,
                serverType = serverType.uppercase(),
                baseUrl = cleanUrl,
                usernameEnc = CredentialVault.encrypt(cleanUser),
                // Preserve secret/password byte-for-byte without trimming special chars or edge spaces
                secretEnc = CredentialVault.encrypt(secret),
                region = cleanRegion,
                bucketName = cleanBucket,
                pathStyle = pathStyle
            )
            val id = networkServerDao.upsert(entity)
            _uiState.update { it.copy(toastMessage = "Saved $displayName (${serverType.uppercase()})") }
            openNetworkServer(entity.copy(id = id))
        }
    }

    fun updateNetworkServer(
        serverId: Long,
        name: String,
        serverType: String,
        baseUrl: String,
        username: String,
        secret: String,
        keepExistingSecretIfBlank: Boolean = true,
        region: String = "auto",
        bucketName: String = "",
        pathStyle: Boolean = true
    ) {
        val cleanUrl = LocalNetworkClient.normalizeBaseUrl(baseUrl)
        if (cleanUrl.isBlank()) {
            _localNetworkState.update {
                it.copy(errorMessage = "Enter a valid http:// or https:// server URL (e.g. https://t3.storage.dev)")
            }
            return
        }
        val existing = networkServers.value.firstOrNull { it.id == serverId } ?: return
        val cleanUser = username.trim()
        val cleanRegion = if (serverType.equals(LocalNetworkClient.TYPE_S3, ignoreCase = true)) {
            S3Client.normalizeRegion(region)
        } else {
            region.trim().ifEmpty { existing.region }
        }
        val cleanBucket = bucketName.trim().trim('/')
        val hostFallback = cleanUrl.substringAfter("://").substringBefore("/")
        val displayName = name.trim().ifBlank {
            when {
                serverType.equals(LocalNetworkClient.TYPE_S3, ignoreCase = true) && cleanBucket.isNotBlank() ->
                    "$hostFallback ($cleanBucket)"
                cleanUser.isNotBlank() -> "$hostFallback ($cleanUser)"
                else -> hostFallback
            }
        }
        val encryptedSecret = if (secret.isEmpty() && keepExistingSecretIfBlank) {
            existing.secretEnc
        } else {
            CredentialVault.encrypt(secret)
        }
        viewModelScope.launch {
            val updated = existing.copy(
                name = displayName,
                serverType = serverType.uppercase(),
                baseUrl = cleanUrl,
                usernameEnc = CredentialVault.encrypt(cleanUser),
                secretEnc = encryptedSecret,
                region = cleanRegion,
                bucketName = cleanBucket,
                pathStyle = pathStyle
            )
            networkServerDao.update(updated)
            _uiState.update { it.copy(toastMessage = "Updated $displayName") }
            openNetworkServer(updated)
        }
    }

    fun testNetworkServerConnection(
        serverType: String,
        baseUrl: String,
        username: String,
        secret: String,
        region: String = "auto",
        bucketName: String = "",
        pathStyle: Boolean = true
    ) {
        viewModelScope.launch {
            _localNetworkState.update {
                it.copy(
                    isTestingConnection = true,
                    connectionTestMessage = null,
                    connectionTestSuccess = null,
                    errorMessage = null
                )
            }
            val result = localNetworkClient.testConnection(
                baseUrl = baseUrl,
                serverType = serverType,
                username = username.trim(),
                secret = secret,
                region = region,
                bucketName = bucketName,
                pathStyle = pathStyle
            )
            _localNetworkState.update {
                it.copy(
                    isTestingConnection = false,
                    connectionTestMessage = result.message,
                    connectionTestSuccess = result.isSuccess
                )
            }
        }
    }

    fun clearNetworkConnectionTest() {
        _localNetworkState.update {
            it.copy(
                isTestingConnection = false,
                connectionTestMessage = null,
                connectionTestSuccess = null,
                errorMessage = null
            )
        }
    }

    fun deleteNetworkServer(serverId: Long) {
        viewModelScope.launch {
            networkServerDao.deleteById(serverId)
            if (_localNetworkState.value.activeServer?.id == serverId) {
                _localNetworkState.value = LocalNetworkUiState()
            }
            _uiState.update { it.copy(toastMessage = "Removed network account") }
        }
    }

    fun openNetworkServer(server: NetworkServerEntity) {
        viewModelScope.launch {
            _localNetworkState.value = LocalNetworkUiState(
                activeServer = server,
                breadcrumbPath = listOf(server.name to ""),
                isLoading = true
            )
            val res = localNetworkClient.browse(server, folderPathOrId = null)
            _localNetworkState.update {
                it.copy(
                    items = res.items,
                    isLoading = false,
                    errorMessage = res.errorMessage
                )
            }
        }
    }

    fun refreshNetworkFolder() {
        val state = _localNetworkState.value
        val server = state.activeServer ?: return
        val currentTarget = state.breadcrumbPath.lastOrNull()?.second?.ifBlank { null }
        viewModelScope.launch {
            _localNetworkState.update { it.copy(isLoading = true, errorMessage = null) }
            val res = localNetworkClient.browse(server, folderPathOrId = currentTarget)
            _localNetworkState.update {
                it.copy(items = res.items, isLoading = false, errorMessage = res.errorMessage)
            }
        }
    }

    fun closeActiveNetworkServer() {
        _localNetworkState.value = LocalNetworkUiState()
    }

    fun browseNetworkFolder(item: NetworkBrowserItem) {
        val server = _localNetworkState.value.activeServer ?: return
        if (!item.isFolder) {
            playNetworkMediaItem(item)
            return
        }
        viewModelScope.launch {
            val nextBreadcrumbs = _localNetworkState.value.breadcrumbPath + (item.name to item.pathOrParentId)
            _localNetworkState.update {
                it.copy(breadcrumbPath = nextBreadcrumbs, isLoading = true, errorMessage = null)
            }
            val res = localNetworkClient.browse(server, folderPathOrId = item.pathOrParentId)
            _localNetworkState.update {
                it.copy(items = res.items, isLoading = false, errorMessage = res.errorMessage)
            }
        }
    }

    fun navigateNetworkFolderUp() {
        val state = _localNetworkState.value
        val server = state.activeServer ?: return
        if (state.breadcrumbPath.size <= 1) {
            _localNetworkState.value = LocalNetworkUiState()
            return
        }
        val parentBreadcrumbs = state.breadcrumbPath.dropLast(1)
        val targetPath = parentBreadcrumbs.last().second.ifBlank { null }
        viewModelScope.launch {
            _localNetworkState.update {
                it.copy(breadcrumbPath = parentBreadcrumbs, isLoading = true, errorMessage = null)
            }
            val res = localNetworkClient.browse(server, folderPathOrId = targetPath)
            _localNetworkState.update {
                it.copy(items = res.items, isLoading = false, errorMessage = res.errorMessage)
            }
        }
    }

    fun playNetworkMediaItem(item: NetworkBrowserItem) {
        if (item.playbackUrl.isBlank()) return
        viewModelScope.launch {
            startPlayback(
                title = item.name,
                sourceUri = item.playbackUrl,
                format = item.format,
                isLocalFile = false,
                initialSubtitles = item.siblingSubtitles,
                posterUrl = item.posterUrl,
                headers = item.requestHeaders
            )
        }
    }

    // ==================== V1.24: PHONE-TO-TV WEB REMOTE & LOCAL WI-FI / SAF SYNC ====================

    fun startWebRemoteServer() {
        val status = webRemoteServer.start(getApplication())
        _webRemoteState.value = WebRemoteUiState(
            isRunning = status.isRunning,
            serverUrl = status.qrUrl,
            pin = status.pin,
            lastReceivedAction = _webRemoteState.value.lastReceivedAction,
            errorMessage = status.errorMessage
        )
    }

    fun stopWebRemoteServer() {
        webRemoteServer.stop()
        _webRemoteState.update { it.copy(isRunning = false) }
    }

    private fun handleRemotePushCommand(cmd: RemotePushCommand): String {
        val payload = cmd.payload.trim()
        viewModelScope.launch {
            when (cmd.action) {
                RemotePushAction.PLAY_STREAM -> {
                    _webRemoteState.update { it.copy(lastReceivedAction = "Stream URL pushed") }
                    onUrlInputChanged(payload)
                    launchFromUrlInput()
                }
                RemotePushAction.LOAD_JSON -> {
                    _webRemoteState.update { it.copy(lastReceivedAction = "JSON Catalog URL pushed") }
                    loadJsonPlaylistFromUrl(payload, openSheetOnSuccess = true, silentOnError = false)
                }
                RemotePushAction.LOAD_M3U -> {
                    _webRemoteState.update { it.copy(lastReceivedAction = "M3U Playlist URL pushed") }
                    onUrlInputChanged(payload)
                    onFormatSelected(StreamFormat.M3U)
                    launchFromUrlInput()
                }
                RemotePushAction.LOAD_AUDIO -> {
                    _webRemoteState.update { it.copy(lastReceivedAction = "External Audio URL pushed") }
                    loadExternalAudioUrlIntoPlayer(payload)
                }
                RemotePushAction.LOAD_SUBTITLE -> {
                    _webRemoteState.update { it.copy(lastReceivedAction = "Subtitle URL pushed") }
                    if (_uiState.value.activeSession != null) {
                        loadExternalSubtitleUrlIntoPlayer(payload)
                    } else {
                        stageRemoteSubtitle(payload)
                    }
                }
                RemotePushAction.LOAD_EPG -> {
                    _webRemoteState.update { it.copy(lastReceivedAction = "EPG Guide URL pushed") }
                    loadEpgFromUrl(payload)
                }
                RemotePushAction.SET_NORDVPN_TOKEN -> {
                    _webRemoteState.update { it.copy(lastReceivedAction = "NordVPN Access Key applied") }
                    loginNordVpnWithToken(payload)
                }
                RemotePushAction.SET_YOUTUBE_API_KEY -> {
                    _webRemoteState.update { it.copy(lastReceivedAction = "YouTube API Key saved") }
                    saveYouTubeApiKey(payload)
                }
                RemotePushAction.IMPORT_SYNC_JSON -> {
                    _webRemoteState.update { it.copy(lastReceivedAction = "Wi-Fi Sync snapshot imported") }
                    importDeviceSyncSnapshotJson(payload)
                }
            }
        }
        return if (cmd.action == RemotePushAction.LOAD_AUDIO && _uiState.value.activeSession == null) {
            "Start playing a video on TV first, then send the audio URL."
        } else {
            "Sent to CineStream: ${cmd.action.label}"
        }
    }

    private fun exportDeviceSyncSnapshotJsonBlocking(): String {
        return kotlinx.coroutines.runBlocking(Dispatchers.IO) {
            exportDeviceSyncSnapshotJson()
        }
    }

    suspend fun exportDeviceSyncSnapshotJson(): String {
        val allHistory = historyRepo.getAllHistory()
        val allFavorites = favoriteRepo.getAll()
        val playlistUrls = prefsRepo.loadJsonPlaylistUrls()
        val snapshot = DeviceSyncSnapshot(
            jsonPlaylistUrls = playlistUrls,
            epgUrl = _epgState.value.epgUrl,
            preferredAudioLanguage = preferredAudioLanguage.value,
            preferredSubtitleLanguage = preferredSubtitleLanguage.value,
            seekIntervalSeconds = seekIntervalSeconds.value,
            nightModeAudioEnabled = nightModeAudioEnabled.value,
            autoPlayUpNextEnabled = autoPlayUpNextEnabled.value,
            favorites = allFavorites,
            history = allHistory
        )
        return DeviceSyncCodec.encode(snapshot)
    }

    fun importDeviceSyncSnapshotJson(rawJson: String) {
        viewModelScope.launch {
            val snapshot = DeviceSyncCodec.decode(rawJson)
            if (snapshot == null) {
                _uiState.update { it.copy(toastMessage = "Invalid CineStream Sync JSON file") }
                return@launch
            }
            val histCount = historyRepo.mergeSyncedHistory(snapshot.history)
            val favCount = favoriteRepo.mergeSyncedFavorites(snapshot.favorites)
            snapshot.jsonPlaylistUrls.forEach { url ->
                loadJsonPlaylistFromUrl(url, openSheetOnSuccess = false, silentOnError = true)
            }
            if (snapshot.preferredAudioLanguage.isNotBlank()) {
                prefsRepo.updatePreferredAudioLanguage(snapshot.preferredAudioLanguage)
            }
            if (snapshot.preferredSubtitleLanguage.isNotBlank()) {
                prefsRepo.updatePreferredSubtitleLanguage(snapshot.preferredSubtitleLanguage)
            }
            prefsRepo.updateSeekIntervalSeconds(snapshot.seekIntervalSeconds)
            prefsRepo.updateNightModeAudioEnabled(snapshot.nightModeAudioEnabled)
            prefsRepo.updateAutoPlayUpNextEnabled(snapshot.autoPlayUpNextEnabled)
            playerManager.setNightModeAudio(snapshot.nightModeAudioEnabled)
            if (snapshot.epgUrl.isNotBlank()) {
                loadEpgFromUrl(snapshot.epgUrl, silent = true)
            }
            _uiState.update {
                it.copy(
                    toastMessage = "Synced $histCount watch records & $favCount watchlist items"
                )
            }
        }
    }

    override fun onCleared() {
        progressPollingJob?.cancel()
        jsonEnrichJob?.cancel()
        volumePersistJob?.cancel()
        sleepTimerJob?.cancel()
        upNextCountdownJob?.cancel()
        channelZapBannerJob?.cancel()
        webRemoteServer.stop()
        MediaPlaybackService.onNotificationTogglePlayPause = null
        MediaPlaybackService.onNotificationStop = null
        MediaPlaybackService.stop(getApplication())
        nordLynxController.disconnectBlocking()
        playerManager.release()
        super.onCleared()
    }
}
