package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.player.PlayerNetworkStats
import com.example.player.VideoFreezeRecoveryAction
import com.example.player.VideoFreezeStatus
import com.example.player.VideoFreezeWatchdog
import com.example.ui.player.PlayerStatsOverlay
import com.example.ui.player.TracksSheet
import com.example.ui.theme.CineStreamTheme
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land")
class VideoFreezeWatchdogTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun watchdogDetectsSilentFreezeAfter3SecondsOfAudioProgressAndEscalatesThroughAll3Tiers() {
        val watchdog = VideoFreezeWatchdog()
        var nowMs = 10_000L
        var posMs = 5_000L
        var frames = 100L

        watchdog.resetForNewMedia(nowMs)
        // Advance past 3.5s start grace with healthy 24 fps rendering (12 frames per 500ms)
        repeat(8) {
            nowMs += 500L
            posMs += 500L
            frames += 12L
            val eval = watchdog.evaluate(
                nowElapsedMs = nowMs,
                isPlaying = true,
                isPlaybackReady = true,
                hasActiveVideoTrack = true,
                isBackgroundAudioActive = false,
                playbackPositionMs = posMs,
                playbackSpeed = 1.0f,
                decoderRenderedCount = frames,
                callbackFrameCount = frames,
                isSoftwareDecoder = false,
                canFallbackToSoftware = true
            )
            assertEquals(VideoFreezeRecoveryAction.NONE, eval.action)
            assertEquals(VideoFreezeStatus.HEALTHY, eval.snapshot.status)
        }

        // Freeze #1: video frames stop completely while audio clock advances every 500ms
        var tier1Action = VideoFreezeRecoveryAction.NONE
        var sawStallingWarning = false
        repeat(8) {
            nowMs += 500L
            posMs += 500L
            val eval = watchdog.evaluate(
                nowElapsedMs = nowMs,
                isPlaying = true,
                isPlaybackReady = true,
                hasActiveVideoTrack = true,
                isBackgroundAudioActive = false,
                playbackPositionMs = posMs,
                playbackSpeed = 1.0f,
                decoderRenderedCount = frames,
                callbackFrameCount = frames,
                isSoftwareDecoder = false,
                canFallbackToSoftware = true
            )
            if (eval.snapshot.status == VideoFreezeStatus.STALLING) {
                sawStallingWarning = true
            }
            if (eval.action != VideoFreezeRecoveryAction.NONE && tier1Action == VideoFreezeRecoveryAction.NONE) {
                tier1Action = eval.action
            }
        }
        assertTrue("Expected early STALLING warning before 3s trigger", sawStallingWarning)
        assertEquals(VideoFreezeRecoveryAction.SOFT_SURFACE_RESYNC, tier1Action)

        // Advance past recovery grace + cooldown (5s) with frames still stuck -> Tier 2 Hard HW Reset
        var tier2Action = VideoFreezeRecoveryAction.NONE
        repeat(18) {
            nowMs += 500L
            posMs += 500L
            val eval = watchdog.evaluate(
                nowElapsedMs = nowMs,
                isPlaying = true,
                isPlaybackReady = true,
                hasActiveVideoTrack = true,
                isBackgroundAudioActive = false,
                playbackPositionMs = posMs,
                playbackSpeed = 1.0f,
                decoderRenderedCount = frames,
                callbackFrameCount = frames,
                isSoftwareDecoder = false,
                canFallbackToSoftware = true
            )
            if (eval.action != VideoFreezeRecoveryAction.NONE && tier2Action == VideoFreezeRecoveryAction.NONE) {
                tier2Action = eval.action
            }
        }
        assertEquals(VideoFreezeRecoveryAction.HARD_HARDWARE_RESET, tier2Action)

        // Freeze #3 (after 2 HW retries) -> Tier 3 Automatic Software / FFmpeg Fallback
        var tier3Action = VideoFreezeRecoveryAction.NONE
        repeat(18) {
            nowMs += 500L
            posMs += 500L
            val eval = watchdog.evaluate(
                nowElapsedMs = nowMs,
                isPlaying = true,
                isPlaybackReady = true,
                hasActiveVideoTrack = true,
                isBackgroundAudioActive = false,
                playbackPositionMs = posMs,
                playbackSpeed = 1.0f,
                decoderRenderedCount = frames,
                callbackFrameCount = frames,
                isSoftwareDecoder = false,
                canFallbackToSoftware = true
            )
            if (eval.action != VideoFreezeRecoveryAction.NONE && tier3Action == VideoFreezeRecoveryAction.NONE) {
                tier3Action = eval.action
            }
        }
        assertEquals(VideoFreezeRecoveryAction.FALLBACK_TO_SOFTWARE, tier3Action)

        // Freeze #4 while already on Software -> SOFTWARE_HARD_RESET
        var swResetAction = VideoFreezeRecoveryAction.NONE
        repeat(18) {
            nowMs += 500L
            posMs += 500L
            val eval = watchdog.evaluate(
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
                canFallbackToSoftware = false
            )
            if (eval.action != VideoFreezeRecoveryAction.NONE && swResetAction == VideoFreezeRecoveryAction.NONE) {
                swResetAction = eval.action
            }
        }
        assertEquals(VideoFreezeRecoveryAction.SOFTWARE_HARD_RESET, swResetAction)

        // Freeze #5 exceeds maxAutoRecoveriesPerMedia (4) -> EXHAUSTED loop guard returns NONE
        var postLimitAction = VideoFreezeRecoveryAction.NONE
        var sawExhausted = false
        repeat(18) {
            nowMs += 500L
            posMs += 500L
            val eval = watchdog.evaluate(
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
                canFallbackToSoftware = false
            )
            if (eval.action != VideoFreezeRecoveryAction.NONE) {
                postLimitAction = eval.action
            }
            if (eval.snapshot.status == VideoFreezeStatus.EXHAUSTED) {
                sawExhausted = true
            }
        }
        assertEquals(VideoFreezeRecoveryAction.NONE, postLimitAction)
        assertTrue("Expected EXHAUSTED status once auto-recovery budget is spent", sawExhausted)
    }

    @Test
    fun watchdogGuardsPreventFalsePositivesOnPauseBufferingAudioOnlyBackgroundAudioAndSeek() {
        val watchdog = VideoFreezeWatchdog()
        var nowMs = 5_000L
        var posMs = 10_000L
        watchdog.resetForNewMedia(nowMs)
        nowMs += 5_000L // past startup grace

        // 1. Paused
        repeat(10) {
            nowMs += 500L
            val eval = watchdog.evaluate(
                nowElapsedMs = nowMs,
                isPlaying = false,
                isPlaybackReady = true,
                hasActiveVideoTrack = true,
                isBackgroundAudioActive = false,
                playbackPositionMs = posMs,
                playbackSpeed = 1.0f,
                decoderRenderedCount = 50L,
                callbackFrameCount = 50L,
                isSoftwareDecoder = false,
                canFallbackToSoftware = true
            )
            assertEquals(VideoFreezeRecoveryAction.NONE, eval.action)
        }

        // 2. Buffering (not STATE_READY)
        repeat(10) {
            nowMs += 500L
            posMs += 500L
            val eval = watchdog.evaluate(
                nowElapsedMs = nowMs,
                isPlaying = true,
                isPlaybackReady = false,
                hasActiveVideoTrack = true,
                isBackgroundAudioActive = false,
                playbackPositionMs = posMs,
                playbackSpeed = 1.0f,
                decoderRenderedCount = 50L,
                callbackFrameCount = 50L,
                isSoftwareDecoder = false,
                canFallbackToSoftware = true
            )
            assertEquals(VideoFreezeRecoveryAction.NONE, eval.action)
        }

        // 3. Audio-only stream
        repeat(10) {
            nowMs += 500L
            posMs += 500L
            val eval = watchdog.evaluate(
                nowElapsedMs = nowMs,
                isPlaying = true,
                isPlaybackReady = true,
                hasActiveVideoTrack = false,
                isBackgroundAudioActive = false,
                playbackPositionMs = posMs,
                playbackSpeed = 1.0f,
                decoderRenderedCount = 0L,
                callbackFrameCount = 0L,
                isSoftwareDecoder = false,
                canFallbackToSoftware = true
            )
            assertEquals(VideoFreezeRecoveryAction.NONE, eval.action)
        }

        // 4. Background audio playback (surface intentionally detached)
        repeat(10) {
            nowMs += 500L
            posMs += 500L
            val eval = watchdog.evaluate(
                nowElapsedMs = nowMs,
                isPlaying = true,
                isPlaybackReady = true,
                hasActiveVideoTrack = true,
                isBackgroundAudioActive = true,
                playbackPositionMs = posMs,
                playbackSpeed = 1.0f,
                decoderRenderedCount = 50L,
                callbackFrameCount = 50L,
                isSoftwareDecoder = false,
                canFallbackToSoftware = true
            )
            assertEquals(VideoFreezeRecoveryAction.NONE, eval.action)
        }

        // 5. Seek grace window suppresses trigger during post-seek decoding
        watchdog.markSeekOrTransition(nowMs, graceMs = 3_500L)
        repeat(6) {
            nowMs += 500L
            posMs += 500L
            val eval = watchdog.evaluate(
                nowElapsedMs = nowMs,
                isPlaying = true,
                isPlaybackReady = true,
                hasActiveVideoTrack = true,
                isBackgroundAudioActive = false,
                playbackPositionMs = posMs,
                playbackSpeed = 1.0f,
                decoderRenderedCount = 50L,
                callbackFrameCount = 50L,
                isSoftwareDecoder = false,
                canFallbackToSoftware = true
            )
            assertEquals(VideoFreezeRecoveryAction.NONE, eval.action)
        }
    }

    @Test
    fun watchdogForgivesTransientHardwareGlitchAfterSustained90SecondsHealthyPlayback() {
        val watchdog = VideoFreezeWatchdog()
        var nowMs = 1_000L
        var posMs = 1_000L
        var frames = 10L
        watchdog.resetForNewMedia(nowMs)

        // Move past startup grace with healthy frames
        repeat(8) {
            nowMs += 500L
            posMs += 500L
            frames += 12L
            watchdog.evaluate(nowMs, true, true, true, false, posMs, 1f, frames, frames, false, true)
        }

        // Trigger Tier 1 soft recovery once
        var firstAction = VideoFreezeRecoveryAction.NONE
        repeat(8) {
            nowMs += 500L
            posMs += 500L
            val eval = watchdog.evaluate(nowMs, true, true, true, false, posMs, 1f, frames, frames, false, true)
            if (eval.action != VideoFreezeRecoveryAction.NONE) firstAction = eval.action
        }
        assertEquals(VideoFreezeRecoveryAction.SOFT_SURFACE_RESYNC, firstAction)

        // Play smoothly for 95 seconds -> transient HW retry count should reset to 0
        repeat(190) {
            nowMs += 500L
            posMs += 500L
            frames += 12L
            watchdog.evaluate(nowMs, true, true, true, false, posMs, 1f, frames, frames, false, true)
        }
        assertEquals(0, watchdog.snapshot(nowMs).hardwareRecoveryAttempts)

        // A later unrelated glitch retries Tier 1 Soft Resync again instead of escalating prematurely
        var secondAction = VideoFreezeRecoveryAction.NONE
        repeat(8) {
            nowMs += 500L
            posMs += 500L
            val eval = watchdog.evaluate(nowMs, true, true, true, false, posMs, 1f, frames, frames, false, true)
            if (eval.action != VideoFreezeRecoveryAction.NONE && secondAction == VideoFreezeRecoveryAction.NONE) {
                secondAction = eval.action
            }
        }
        assertEquals(VideoFreezeRecoveryAction.SOFT_SURFACE_RESYNC, secondAction)
    }

    @Test
    fun watchdogDualSignalTracksCallbackOrDecoderCountersAndCalculatesLiveRenderedFps() {
        val watchdog = VideoFreezeWatchdog()
        var nowMs = 1_000L
        var posMs = 1_000L
        var callbackCount = 0L
        watchdog.resetForNewMedia(nowMs)

        // Decoder counter stays 0 (e.g. renderer without MediaCodec counters), but callback increments at 24 fps
        repeat(8) {
            nowMs += 500L
            posMs += 500L
            callbackCount += 12L
            val eval = watchdog.evaluate(
                nowElapsedMs = nowMs,
                isPlaying = true,
                isPlaybackReady = true,
                hasActiveVideoTrack = true,
                isBackgroundAudioActive = false,
                playbackPositionMs = posMs,
                playbackSpeed = 1.0f,
                decoderRenderedCount = 0L,
                callbackFrameCount = callbackCount,
                isSoftwareDecoder = false,
                canFallbackToSoftware = true
            )
            assertEquals(VideoFreezeRecoveryAction.NONE, eval.action)
            assertEquals(VideoFreezeStatus.HEALTHY, eval.snapshot.status)
        }

        val snap = watchdog.snapshot(nowMs)
        assertTrue("Expected live rendered FPS around 24 fps, got ${snap.renderedFps}", snap.renderedFps in 18f..32f)
        assertTrue("Expected statusSummary to contain 'OK' and 'fps', got ${snap.statusSummary}", snap.statusSummary.contains("OK") && snap.statusSummary.contains("fps"))
        assertFalse(snap.isFreezeDetected)
    }

    @Test
    fun watchdogManualRecoveryIncrementsCountAndSetsGraceWindow() {
        val watchdog = VideoFreezeWatchdog()
        val startMs = 20_000L
        watchdog.resetForNewMedia(startMs)
        watchdog.markManualRecovery(startMs + 5_000L)

        val snap = watchdog.snapshot(startMs + 5_100L)
        assertEquals(1, snap.manualRecoveries)
        assertEquals(1, snap.totalRecoveries)
        assertEquals(VideoFreezeStatus.RECOVERING, snap.status)
        assertTrue(snap.statusSummary.contains("Recovering"))
    }

    @Test
    fun statsForNerdsOverlay_displaysVideoHealthAndTriggersManualUnfreezeAction() {
        val statsFlow = MutableStateFlow(
            PlayerNetworkStats(
                playbackStateLabel = "PLAYING",
                videoWidth = 1920,
                videoHeight = 1080,
                videoFps = 24f,
                videoFreezeStatus = VideoFreezeStatus.STALLING,
                videoFreezeStatusLabel = "Frozen 2.0s",
                isVideoFreezeDetected = true
            )
        )
        var unfreezeClicked = false

        composeRule.setContent {
            CineStreamTheme {
                PlayerStatsOverlay(
                    statsFlow = statsFlow,
                    isTv = true,
                    showCloseButton = false,
                    onClose = {},
                    onUnfreezeVideo = { unfreezeClicked = true }
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("stats_video_health_value").assertIsDisplayed()
        composeRule.onNodeWithText("Frozen 2.0s").assertIsDisplayed()
        composeRule.onNodeWithTag("stats_unfreeze_video_button").assertIsDisplayed().performClick()
        assertTrue("Expected Stats for Nerds Unfreeze pill to trigger callback", unfreezeClicked)
    }

    @Test
    fun tracksSheetMoreOptions_displaysUnfreezeVideoCardWithRecoveryCountAndTriggersAction() {
        var unfreezeClicked = false

        composeRule.setContent {
            CineStreamTheme {
                TracksSheet(
                    videoTracks = emptyList(),
                    audioTracks = emptyList(),
                    videoFreezeRecoveryCount = 2,
                    onUnfreezeVideo = { unfreezeClicked = true },
                    onDismiss = {},
                    onSelectVideoTrack = {},
                    onSelectAudioTrack = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("tracks_unfreeze_video_button").assertIsDisplayed()
        composeRule.onNodeWithText("Recovered ×2 this video · Flush surface & decoder").assertIsDisplayed()
        composeRule.onNodeWithTag("tracks_unfreeze_video_button").performClick()
        assertTrue("Expected More Options Unfreeze Video card to trigger callback", unfreezeClicked)
    }

    @Test
    fun watchdogDetectsStrayFrameSlideshowFreezeInsteadOfResettingTimer() {
        val watchdog = VideoFreezeWatchdog()
        var nowMs = 10_000L
        var posMs = 20_000L
        var frames = 200L
        watchdog.resetForNewMedia(nowMs)

        // Warm up past startup grace at 24 fps
        repeat(8) {
            nowMs += 500L
            posMs += 500L
            frames += 12L
            watchdog.evaluate(nowMs, true, true, true, false, posMs, 1f, frames, frames, false, true)
        }

        // Now HW decoder chokes into a 0.5 fps slideshow: 1 stray frame every 2 seconds while audio advances!
        var triggeredAction = VideoFreezeRecoveryAction.NONE
        for (tick in 1..12) {
            nowMs += 500L
            posMs += 500L
            if (tick % 4 == 0) {
                frames += 1L // 1 stray frame every 2.0s (0.5 fps slideshow)
            }
            val eval = watchdog.evaluate(
                nowElapsedMs = nowMs,
                isPlaying = true,
                isPlaybackReady = true,
                hasActiveVideoTrack = true,
                isBackgroundAudioActive = false,
                playbackPositionMs = posMs,
                playbackSpeed = 1.0f,
                decoderRenderedCount = frames,
                callbackFrameCount = frames,
                isSoftwareDecoder = false,
                canFallbackToSoftware = true
            )
            if (eval.action != VideoFreezeRecoveryAction.NONE && triggeredAction == VideoFreezeRecoveryAction.NONE) {
                triggeredAction = eval.action
            }
        }
        assertEquals(
            "0.5 fps stray-frame slideshow must still trigger automatic recovery",
            VideoFreezeRecoveryAction.SOFT_SURFACE_RESYNC,
            triggeredAction
        )
    }

    @Test
    fun watchdogDetectsDropChokeEvenWhenMetadataCallbackStillTicks() {
        val watchdog = VideoFreezeWatchdog()
        var nowMs = 5_000L
        var posMs = 10_000L
        var decoderFrames = 100L
        var callbackFrames = 100L
        var droppedFrames = 0L
        watchdog.resetForNewMedia(nowMs)

        // Healthy playback establishes decoder counter baseline
        repeat(8) {
            nowMs += 500L
            posMs += 500L
            decoderFrames += 12L
            callbackFrames += 12L
            watchdog.evaluate(
                nowElapsedMs = nowMs,
                isPlaying = true,
                isPlaybackReady = true,
                hasActiveVideoTrack = true,
                isBackgroundAudioActive = false,
                playbackPositionMs = posMs,
                playbackSpeed = 1.0f,
                decoderRenderedCount = decoderFrames,
                callbackFrameCount = callbackFrames,
                isSoftwareDecoder = false,
                canFallbackToSoftware = true,
                droppedFrameCount = droppedFrames
            )
        }

        // Surface deadlocks: MediaCodec drops 10 frames/tick (0 rendered), while metadata callback still ticks
        var triggeredAction = VideoFreezeRecoveryAction.NONE
        repeat(10) {
            nowMs += 500L
            posMs += 500L
            callbackFrames += 12L
            droppedFrames += 10L
            val eval = watchdog.evaluate(
                nowElapsedMs = nowMs,
                isPlaying = true,
                isPlaybackReady = true,
                hasActiveVideoTrack = true,
                isBackgroundAudioActive = false,
                playbackPositionMs = posMs,
                playbackSpeed = 1.0f,
                decoderRenderedCount = decoderFrames,
                callbackFrameCount = callbackFrames,
                isSoftwareDecoder = false,
                canFallbackToSoftware = true,
                droppedFrameCount = droppedFrames
            )
            if (eval.action != VideoFreezeRecoveryAction.NONE && triggeredAction == VideoFreezeRecoveryAction.NONE) {
                triggeredAction = eval.action
            }
        }
        assertEquals(
            "Callback ticks must not mask 0-rendered + surging dropped frames deadlock",
            VideoFreezeRecoveryAction.SOFT_SURFACE_RESYNC,
            triggeredAction
        )
    }

    @Test
    fun watchdogDetectsBufferedDecoderDeadlockWithoutFalseTriggeringOnLowNetworkBuffer() {
        val watchdog = VideoFreezeWatchdog()
        var nowMs = 10_000L
        val posMs = 60_000L
        val frames = 500L
        watchdog.resetForNewMedia(nowMs)
        nowMs += 4_000L // past startup grace

        // 1. Real network starvation (bufferAheadMs = 1.5s) must NEVER trigger recovery
        repeat(20) {
            nowMs += 500L
            val eval = watchdog.evaluate(
                nowElapsedMs = nowMs,
                isPlaying = false,
                isPlaybackReady = false,
                hasActiveVideoTrack = true,
                isBackgroundAudioActive = false,
                playbackPositionMs = posMs,
                playbackSpeed = 1.0f,
                decoderRenderedCount = frames,
                callbackFrameCount = frames,
                isSoftwareDecoder = false,
                canFallbackToSoftware = true,
                playWhenReady = true,
                isBuffering = true,
                bufferAheadMs = 1_500L
            )
            assertEquals(VideoFreezeRecoveryAction.NONE, eval.action)
        }

        // 2. Stuck in STATE_BUFFERING with 18 seconds ALREADY buffered in RAM -> decoder deadlock triggers after 6s
        var triggeredAction = VideoFreezeRecoveryAction.NONE
        repeat(16) {
            nowMs += 500L
            val eval = watchdog.evaluate(
                nowElapsedMs = nowMs,
                isPlaying = false,
                isPlaybackReady = false,
                hasActiveVideoTrack = true,
                isBackgroundAudioActive = false,
                playbackPositionMs = posMs,
                playbackSpeed = 1.0f,
                decoderRenderedCount = frames,
                callbackFrameCount = frames,
                isSoftwareDecoder = false,
                canFallbackToSoftware = true,
                playWhenReady = true,
                isBuffering = true,
                bufferAheadMs = 18_000L
            )
            if (eval.action != VideoFreezeRecoveryAction.NONE && triggeredAction == VideoFreezeRecoveryAction.NONE) {
                triggeredAction = eval.action
            }
        }
        assertEquals(VideoFreezeRecoveryAction.SOFT_SURFACE_RESYNC, triggeredAction)
    }

    @Test
    fun watchdogForgivesConsecutiveRecoveryBudgetAfterSustainedPlaybackOrUserSeek() {
        val watchdog = VideoFreezeWatchdog()
        var nowMs = 1_000L
        var posMs = 1_000L
        var frames = 100L
        watchdog.resetForNewMedia(nowMs)

        // Warm up past grace
        repeat(8) {
            nowMs += 500L
            posMs += 500L
            frames += 12L
            watchdog.evaluate(nowMs, true, true, true, false, posMs, 1f, frames, frames, false, true)
        }

        // Exhaust all 4 consecutive auto recoveries back-to-back
        var autoCount = 0
        repeat(80) {
            nowMs += 500L
            posMs += 500L
            val eval = watchdog.evaluate(nowMs, true, true, true, false, posMs, 1f, frames, frames, false, true)
            if (eval.action != VideoFreezeRecoveryAction.NONE) autoCount++
        }
        assertEquals(4, autoCount)
        assertEquals(VideoFreezeStatus.EXHAUSTED, watchdog.snapshot(nowMs).status)

        // User seeks past bad chapter -> consecutive budget re-arms immediately
        watchdog.markSeekOrTransition(nowMs, resetConsecutiveBudget = true)
        posMs += 15_000L
        assertEquals(VideoFreezeStatus.HEALTHY, watchdog.snapshot(nowMs).status)

        // Play smoothly for 100s, then hit a new unrelated freeze -> must recover again!
        repeat(200) {
            nowMs += 500L
            posMs += 500L
            frames += 12L
            watchdog.evaluate(nowMs, true, true, true, false, posMs, 1f, frames, frames, false, true)
        }

        var recoveredLater = VideoFreezeRecoveryAction.NONE
        repeat(10) {
            nowMs += 500L
            posMs += 500L
            val eval = watchdog.evaluate(nowMs, true, true, true, false, posMs, 1f, frames, frames, false, true)
            if (eval.action != VideoFreezeRecoveryAction.NONE && recoveredLater == VideoFreezeRecoveryAction.NONE) {
                recoveredLater = eval.action
            }
        }
        assertEquals(VideoFreezeRecoveryAction.SOFT_SURFACE_RESYNC, recoveredLater)
    }

    @Test
    fun computeRecoveryResumePositionMsHopsForwardSafelyOnVodAndNeverOvershootsEofOrLive() {
        assertEquals(
            61_000L,
            VideoFreezeWatchdog.computeRecoveryResumePositionMs(
                currentPositionMs = 60_000L,
                durationMs = 3_600_000L,
                isLiveStream = false,
                forwardNudgeMs = 1_000L
            )
        )
        // Clamped near EOF so recovery never jumps past end of movie
        assertEquals(
            98_500L,
            VideoFreezeWatchdog.computeRecoveryResumePositionMs(
                currentPositionMs = 98_200L,
                durationMs = 100_000L,
                isLiveStream = false,
                forwardNudgeMs = 2_000L
            )
        )
        // Live streams never nudge ahead of live edge
        assertEquals(
            45_000L,
            VideoFreezeWatchdog.computeRecoveryResumePositionMs(
                currentPositionMs = 45_000L,
                durationMs = 0L,
                isLiveStream = true,
                forwardNudgeMs = 1_000L
            )
        )
    }

    @Test
    fun buildVersionIsV151() {
        assertEquals(57, BuildConfig.VERSION_CODE)
        assertEquals("1.57", BuildConfig.VERSION_NAME)
    }
}
