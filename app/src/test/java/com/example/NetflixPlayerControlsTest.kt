package com.example

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import com.example.model.AspectRatioMode
import com.example.model.CollectionMovie
import com.example.model.JsonPlaylistItem
import com.example.model.MediaContentType
import com.example.model.SeriesEpisode
import com.example.model.SeriesSeason
import com.example.model.StreamFormat
import com.example.model.TrackOption
import com.example.player.PlaybackProgressState
import com.example.ui.player.AudioQualityBadgeFormatter
import com.example.ui.player.AudioQualitySheetContent
import com.example.ui.player.NetflixCenterTransport
import com.example.ui.player.NetflixSideSeekHud
import com.example.ui.player.PlayerBottomBar
import com.example.ui.player.PlaylistTransportNavState
import com.example.ui.player.PlaylistTransportResolver
import com.example.ui.player.SeekAccumulationState
import com.example.ui.theme.CineStreamTheme
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NetflixPlayerControlsTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun seekAccumulation_stacksSameDirection_andResetsOnReversal() {
        var state = SeekAccumulationState.IDLE
        assertFalse(state.isActive)

        state = state.accumulate(10)
        assertTrue(state.isActive)
        assertEquals(1, state.direction)
        assertEquals("+10s", state.formattedLabel())

        state = state.accumulate(10)
        assertEquals("+20s", state.formattedLabel())

        state = state.accumulate(15)
        assertEquals("+35s", state.formattedLabel())

        // Opposite direction immediately flips without subtracting into stale state
        state = state.accumulate(-10)
        assertEquals(-1, state.direction)
        assertEquals("-10s", state.formattedLabel())

        state = state.accumulate(-10)
        assertEquals("-20s", state.formattedLabel())
    }

    @Test
    fun playlistTransportResolver_resolvesPrevNextForSeriesCollectionsM3uAndStandalone() {
        val ep1 = SeriesEpisode(id = "ep1", seasonNumber = 1, episodeNumber = 1, title = "Pilot", url = "https://cdn.example/s1e1.mkv")
        val ep2 = SeriesEpisode(id = "ep2", seasonNumber = 1, episodeNumber = 2, title = "Second", url = "https://cdn.example/s1e2.mkv")
        val ep3 = SeriesEpisode(id = "ep3", seasonNumber = 1, episodeNumber = 3, title = "Finale", url = "https://cdn.example/s1e3.mkv")
        val series = JsonPlaylistItem(
            id = "series-1",
            title = "Test Series",
            url = ep1.url,
            contentType = MediaContentType.SERIES,
            seasons = listOf(SeriesSeason(seasonNumber = 1, title = "Season 1", episodes = listOf(ep1, ep2, ep3)))
        )

        // First episode: Prev disabled, Next enabled
        val firstNav = PlaylistTransportResolver.resolve(series, "ep1", m3uEntryCount = 0)
        assertTrue(firstNav.showPrevNext)
        assertFalse(firstNav.hasPrevious)
        assertTrue(firstNav.hasNext)
        assertNull(series.findPreviousEpisode("ep1"))
        assertEquals("ep2", series.findNextEpisode("ep1")?.id)

        // Middle episode: both enabled
        val midNav = PlaylistTransportResolver.resolve(series, "ep2", m3uEntryCount = 0)
        assertTrue(midNav.showPrevNext)
        assertTrue(midNav.hasPrevious)
        assertTrue(midNav.hasNext)
        assertEquals("ep1", series.findPreviousEpisode("ep2")?.id)
        assertEquals("ep3", series.findNextEpisode("ep2")?.id)

        // Collection movies
        val m1 = CollectionMovie(id = "m1", title = "Part I", url = "https://cdn.example/m1.mkv", order = 1)
        val m2 = CollectionMovie(id = "m2", title = "Part II", url = "https://cdn.example/m2.mkv", order = 2)
        val collection = JsonPlaylistItem(
            id = "col-1",
            title = "Trilogy",
            url = m1.url,
            contentType = MediaContentType.COLLECTION,
            collectionMovies = listOf(m1, m2)
        )
        val colNav = PlaylistTransportResolver.resolve(collection, "m2", m3uEntryCount = 0)
        assertTrue(colNav.showPrevNext)
        assertTrue(colNav.isCollection)
        assertTrue(colNav.hasPrevious)
        assertFalse(colNav.hasNext)
        assertEquals("m1", collection.findPreviousCollectionMovie("m2")?.id)

        // M3U multi-channel playlist
        val m3uNav = PlaylistTransportResolver.resolve(null, null, m3uEntryCount = 5)
        assertTrue(m3uNav.showPrevNext)
        assertTrue(m3uNav.isM3uQueue)
        assertTrue(m3uNav.hasPrevious)
        assertTrue(m3uNav.hasNext)

        // Standalone video: hides Prev/Next completely
        val soloNav = PlaylistTransportResolver.resolve(null, null, m3uEntryCount = 0)
        assertFalse(soloNav.showPrevNext)
    }

    @Test
    fun audioQualityBadgeFormatter_formatsLanguageQualityAndOverrides() {
        val enAudio = TrackOption("a1", 0, 0, "English · EAC3 5.1", "EAC3 · 6ch", "en", isSelected = true)
        val hiAudio = TrackOption("a2", 0, 1, "Hindi · AAC 2.0", "AAC · 2ch", "hi", isSelected = false)
        val v1080 = TrackOption("v1", 1, 0, "1080p", "HEVC · 6.2 Mbps", null, isSelected = true)
        val v720 = TrackOption("v2", 1, 1, "720p", "HEVC · 3.1 Mbps", null, isSelected = true)

        // Adaptive ABR (multiple video tracks selected) -> shows live height without override highlight
        val autoSummary = AudioQualityBadgeFormatter.format(
            audioTracks = listOf(enAudio, hiAudio),
            videoTracks = listOf(v1080, v720),
            videoHeight = 1080
        )
        assertEquals("EN · 1080p", autoSummary.combinedLabel)
        assertFalse(autoSummary.isQualityLocked)
        assertFalse(autoSummary.hasActiveOverride)

        // Locked single 4K track -> override highlight active
        val v4k = TrackOption("v4k", 1, 0, "2160p 4K", "HEVC HDR", null, isSelected = true)
        val lockedSummary = AudioQualityBadgeFormatter.format(
            audioTracks = listOf(enAudio, hiAudio),
            videoTracks = listOf(v4k, v1080.copy(isSelected = false)),
            videoHeight = 2160
        )
        assertEquals("EN · 4K", lockedSummary.combinedLabel)
        assertTrue(lockedSummary.isQualityLocked)
        assertTrue(lockedSummary.hasActiveOverride)

        // External audio active -> EXT badge + override highlight
        val extSummary = AudioQualityBadgeFormatter.format(
            audioTracks = listOf(enAudio.copy(isSelected = false)),
            videoTracks = emptyList(),
            videoHeight = 720,
            isExternalAudioActive = true
        )
        assertEquals("EXT · 720p", extSummary.combinedLabel)
        assertTrue(extSummary.hasActiveOverride)
        assertFalse(extSummary.hasActiveSubtitles)

        // Active subtitles -> compact CC badge appears cleanly between audio and resolution
        val ccSummary = AudioQualityBadgeFormatter.format(
            audioTracks = listOf(enAudio, hiAudio),
            videoTracks = listOf(v1080, v720),
            videoHeight = 1080,
            hasActiveSubtitles = true
        )
        assertEquals("EN · CC · 1080p", ccSummary.combinedLabel)
        assertTrue(ccSummary.hasActiveSubtitles)
        assertFalse(ccSummary.hasActiveOverride)

        // Fallback minimal state with CC active
        val fallbackCc = AudioQualityBadgeFormatter.format(
            audioTracks = emptyList(),
            videoTracks = emptyList(),
            videoHeight = 0,
            hasActiveSubtitles = true
        )
        assertEquals("Audio · CC · HD", fallbackCc.combinedLabel)
        assertTrue(fallbackCc.hasActiveSubtitles)
    }

    @Test
    fun netflixCenterTransport_displaysDynamicSeekInterval_andStaysInteractiveWhileBuffering() {
        var playPauseClicks = 0
        var rewindClicks = 0
        var forwardClicks = 0
        var prevClicks = 0
        var nextClicks = 0

        composeRule.setContent {
            CineStreamTheme {
                Box(modifier = Modifier.fillMaxSize()) {
                    NetflixCenterTransport(
                        isPlaying = true,
                        isBuffering = true,
                        isTv = false,
                        seekIntervalSeconds = 15,
                        playlistNav = PlaylistTransportNavState(
                            showPrevNext = true,
                            hasPrevious = true,
                            hasNext = true
                        ),
                        playPauseFocusRequester = remember { FocusRequester() },
                        onRewind = { rewindClicks++ },
                        onTogglePlayPause = { playPauseClicks++ },
                        onForward = { forwardClicks++ },
                        onPreviousItem = { prevClicks++ },
                        onNextItem = { nextClicks++ }
                    )
                }
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("player_transport_buffering_ring").assertIsDisplayed()
        composeRule.onNodeWithTag("player_rewind_interval_label", useUnmergedTree = true).assertTextEquals("15")
        composeRule.onNodeWithTag("player_forward_interval_label", useUnmergedTree = true).assertTextEquals("15")

        composeRule.onNodeWithTag("player_play_pause_button").performClick()
        composeRule.onNodeWithTag("player_rewind_button").performClick()
        composeRule.onNodeWithTag("player_forward_button").performClick()
        composeRule.onNodeWithTag("player_prev_item_button").performClick()
        composeRule.onNodeWithTag("player_next_item_button").performClick()
        composeRule.waitForIdle()

        assertEquals(1, playPauseClicks)
        assertEquals(1, rewindClicks)
        assertEquals(1, forwardClicks)
        assertEquals(1, prevClicks)
        assertEquals(1, nextClicks)
    }

    @Test
    fun netflixCenterTransport_hidesPrevNextForStandaloneStream() {
        composeRule.setContent {
            CineStreamTheme {
                NetflixCenterTransport(
                    isPlaying = false,
                    isBuffering = false,
                    isTv = false,
                    seekIntervalSeconds = 30,
                    playlistNav = PlaylistTransportNavState(showPrevNext = false),
                    playPauseFocusRequester = remember { FocusRequester() },
                    onRewind = {},
                    onTogglePlayPause = {},
                    onForward = {},
                    onPreviousItem = {},
                    onNextItem = {}
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("player_rewind_interval_label", useUnmergedTree = true).assertTextEquals("30")
        composeRule.onNodeWithTag("player_forward_interval_label", useUnmergedTree = true).assertTextEquals("30")
        composeRule.onNodeWithTag("player_prev_item_button").assertDoesNotExist()
        composeRule.onNodeWithTag("player_next_item_button").assertDoesNotExist()
    }

    @Test
    fun netflixSideSeekHud_rendersLeftAndRightCumulativeCounters() {
        composeRule.setContent {
            CineStreamTheme {
                NetflixSideSeekHud(
                    seekState = SeekAccumulationState(direction = 1, accumulatedSeconds = 30, pulseNonce = 3),
                    isForward = true
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("player_seek_hud_right").assertIsDisplayed()
        composeRule.onNodeWithText("+30s").assertIsDisplayed()
    }

    @Test
    fun playerBottomBar_rendersCombinedAudioQualityPill_andOpensSheetCallback() {
        var openedAudioQuality = 0
        val progressFlow = MutableStateFlow(
            PlaybackProgressState(currentPositionMs = 60_000L, durationMs = 600_000L)
        )
        val summary = AudioQualityBadgeFormatter.format(
            audioTracks = listOf(TrackOption("a1", 0, 0, "English", "EAC3 5.1", "en", isSelected = true)),
            videoTracks = listOf(TrackOption("v1", 1, 0, "1080p", "HEVC", null, isSelected = true)),
            videoHeight = 1080,
            hasActiveSubtitles = true
        )

        composeRule.setContent {
            CineStreamTheme {
                PlayerBottomBar(
                    progressStateFlow = progressFlow,
                    volumePercent = 100,
                    playbackSpeed = 1.0f,
                    aspectRatioMode = AspectRatioMode.FIT,
                    hasNextEpisode = false,
                    isTv = false,
                    showSpeedMenu = false,
                    audioQualitySummary = summary,
                    audioQualityButtonFocusRequester = remember { FocusRequester() },
                    volumeButtonFocusRequester = remember { FocusRequester() },
                    speedButtonFocusRequester = remember { FocusRequester() },
                    seekBarFocusRequester = remember { FocusRequester() },
                    onOpenAudioQuality = { openedAudioQuality++ },
                    onPlayNextEpisode = {},
                    onOpenVolumeBoost = {},
                    onOpenSpeedMenu = {},
                    onDismissSpeedMenu = {},
                    onSelectSpeed = {},
                    onCycleAspectRatio = {},
                    onToggleOrientation = {},
                    onSeekCommit = {},
                    onScrubbingStateChanged = {},
                    onInteraction = {}
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("player_audio_quality_button").assertIsDisplayed()
        composeRule.onNodeWithText("EN · CC · 1080p", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("player_audio_quality_button").performClick()
        composeRule.waitForIdle()

        assertEquals(1, openedAudioQuality)
    }

    @Test
    @Config(qualifiers = "w720dp-h420dp-land")
    fun audioQualitySheetContent_rendersSideBySideColumnsWithSubtitlesUnderAudio_andDispatchesSelections() {
        val en = TrackOption("a1", 0, 0, "English", "EAC3 5.1", "en", isSelected = true)
        val hi = TrackOption("a2", 0, 1, "Hindi", "AAC 2.0", "hi", isSelected = false)
        val subEn = TrackOption("s1", 2, 0, "English", "SRT", "en", isSelected = true)
        val subEs = TrackOption("s2", 2, 1, "Spanish", "External SRT", "es", isSelected = false, isExternal = true)
        val q1080 = TrackOption("v1", 1, 0, "1080p", "HEVC · 7.2 Mbps", null, isSelected = false)
        val q720 = TrackOption("v2", 1, 1, "720p", "HEVC · 3.1 Mbps", null, isSelected = false)

        var selectedAudio: TrackOption? = null
        var selectedSubtitle: TrackOption? = null
        var disabledSubtitles = 0
        var openedSubtitleSettings = 0
        var selectedVideo: TrackOption? = q720
        var videoAutoSelected = false
        var nightToggled: Boolean? = null
        var openedMore = 0

        composeRule.setContent {
            CineStreamTheme {
                Box(modifier = Modifier.fillMaxSize()) {
                    AudioQualitySheetContent(
                        audioTracks = listOf(en, hi),
                        videoTracks = listOf(q1080, q720),
                        videoHeight = 1080,
                        subtitleTracks = listOf(subEn, subEs),
                        subtitlesDisabled = false,
                        subtitleOffsetMs = 250L,
                        hasSecondarySubtitle = true,
                        nightModeAudioEnabled = false,
                        onSelectAudioTrack = { selectedAudio = it },
                        onSelectSubtitleTrack = { selectedSubtitle = it },
                        onDisableSubtitles = { disabledSubtitles++ },
                        onOpenSubtitleSettings = { openedSubtitleSettings++ },
                        onSelectVideoTrack = {
                            if (it == null) videoAutoSelected = true
                            selectedVideo = it
                        },
                        onToggleNightModeAudio = { nightToggled = it },
                        onOpenMoreSettings = { openedMore++ },
                        onDismiss = {}
                    )
                }
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("audio_quality_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("audio_quality_audio_column").assertIsDisplayed()
        composeRule.onNodeWithTag("audio_quality_resolution_column").assertIsDisplayed()
        composeRule.onNodeWithText("EN · CC · 1080p", useUnmergedTree = true).assertIsDisplayed()

        composeRule.onNodeWithTag("audio_quality_audio_row_1").performClick()
        composeRule.onNodeWithTag("audio_quality_video_row_0").performClick()
        composeRule.onNodeWithTag("audio_quality_video_auto").performClick()
        composeRule.onNodeWithTag("audio_quality_night_mode_toggle").performScrollTo().performClick()
        composeRule.onNodeWithTag("audio_quality_subtitles_header").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("audio_quality_subtitle_off").performScrollTo().performClick()
        composeRule.onNodeWithTag("audio_quality_subtitle_row_1").performScrollTo().performClick()
        composeRule.onNodeWithTag("audio_quality_subtitle_import_style_button").performScrollTo().performClick()
        composeRule.onNodeWithTag("audio_quality_more_settings_button").performClick()
        composeRule.waitForIdle()

        assertEquals("a2", selectedAudio?.id)
        assertEquals("s2", selectedSubtitle?.id)
        assertEquals(1, disabledSubtitles)
        assertEquals(1, openedSubtitleSettings)
        assertTrue(videoAutoSelected)
        assertNull(selectedVideo)
        assertEquals(true, nightToggled)
        assertEquals(1, openedMore)
        assertEquals(57, BuildConfig.VERSION_CODE)
        assertEquals("1.57", BuildConfig.VERSION_NAME)
    }

    @Test
    @Config(qualifiers = "w720dp-h420dp-land")
    fun audioQualitySheetContent_showsEmptySubtitleHintAndImportStyleAction_whenNoEmbeddedSubtitles() {
        var openedSubtitleSettings = 0

        composeRule.setContent {
            CineStreamTheme {
                Box(modifier = Modifier.fillMaxSize()) {
                    AudioQualitySheetContent(
                        audioTracks = emptyList(),
                        videoTracks = emptyList(),
                        videoHeight = 1080,
                        subtitleTracks = emptyList(),
                        subtitlesDisabled = true,
                        onSelectAudioTrack = {},
                        onOpenSubtitleSettings = { openedSubtitleSettings++ },
                        onSelectVideoTrack = {},
                        onOpenMoreSettings = {},
                        onDismiss = {}
                    )
                }
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("audio_quality_subtitle_off").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("audio_quality_subtitle_empty_hint").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("audio_quality_subtitle_import_style_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertEquals(1, openedSubtitleSettings)
    }
}
