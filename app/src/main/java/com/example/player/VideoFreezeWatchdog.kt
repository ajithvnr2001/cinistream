package com.example.player

import java.util.Locale
import kotlin.math.roundToInt

/**
 * Escalating recovery action chosen by [VideoFreezeWatchdog] when audio continues advancing while
 * video frame rendering has silently frozen.
 */
enum class VideoFreezeRecoveryAction {
    /** Playback is healthy or inside a non-triggering window (paused, buffering, seek grace, etc.). */
    NONE,

    /**
     * Tier 1 (Hardware Retry #1): Fast non-destructive recovery — detach/re-attach the video
     * surface and run an in-buffer CLOSEST_SYNC micro-seek at the current timestamp.
     */
    SOFT_SURFACE_RESYNC,

    /**
     * Tier 2 (Hardware Retry #2): Full renderer flush/teardown, disable async MediaCodec queueing
     * if active, and resume hardware playback at the exact timestamp.
     */
    HARD_HARDWARE_RESET,

    /**
     * Tier 3 (After 2 Hardware Retries): Blocklist the stalled hardware decoder for this session
     * and switch seamlessly to Software / NextLib FFmpeg at the exact playback position.
     */
    FALLBACK_TO_SOFTWARE,

    /**
     * Recovery when already running on a software/FFmpeg decoder — clean surface & renderer reset
     * at the exact playback position.
     */
    SOFTWARE_HARD_RESET
}

enum class VideoFreezeStatus {
    HEALTHY,
    STALLING,
    RECOVERING,
    EXHAUSTED
}

data class VideoFreezeSnapshot(
    val status: VideoFreezeStatus = VideoFreezeStatus.HEALTHY,
    val renderedFps: Float = 0f,
    val stalledDurationMs: Long = 0L,
    val hardwareRecoveryAttempts: Int = 0,
    val totalAutoRecoveries: Int = 0,
    val manualRecoveries: Int = 0,
    val isFreezeDetected: Boolean = false,
    val statusSummary: String = "OK"
) {
    val totalRecoveries: Int
        get() = totalAutoRecoveries + manualRecoveries
}

data class VideoFreezeEvaluation(
    val action: VideoFreezeRecoveryAction,
    val snapshot: VideoFreezeSnapshot
)

/**
 * Pure, deterministic watchdog that detects silent Android / Android TV video decoder freezes
 * (where ExoPlayer's audio master clock keeps advancing while 0 new video frames are rendered)
 * and orchestrates 3-tier automatic recovery:
 *
 * 1. Tier 1 (`SOFT_SURFACE_RESYNC`): Detach/re-attach surface + in-buffer keyframe micro-seek.
 * 2. Tier 2 (`HARD_HARDWARE_RESET`): Full renderer reset + disable async queueing on hardware.
 * 3. Tier 3 (`FALLBACK_TO_SOFTWARE`): Blocklist hung HW codec + switch to Software / FFmpeg.
 *
 * Strict false-positive guards prevent triggering during pauses, buffering, seeks, track switches,
 * audio-only streams, or background-audio playback.
 */
class VideoFreezeWatchdog(
    private val freezeThresholdMs: Long = DEFAULT_FREEZE_THRESHOLD_MS,
    private val minAudioProgressMs: Long = DEFAULT_MIN_AUDIO_PROGRESS_MS,
    private val stallWarningMs: Long = DEFAULT_STALL_WARNING_MS,
    private val startOrSeekGraceMs: Long = DEFAULT_START_OR_SEEK_GRACE_MS,
    private val recoveryCooldownMs: Long = DEFAULT_RECOVERY_COOLDOWN_MS,
    private val hardwareRetriesBeforeSw: Int = DEFAULT_HARDWARE_RETRIES_BEFORE_SW,
    private val maxAutoRecoveriesPerMedia: Int = DEFAULT_MAX_AUTO_RECOVERIES_PER_MEDIA,
    private val stablePlaybackResetWindowMs: Long = STABLE_PLAYBACK_RESET_WINDOW_MS,
    private val allowBufferedDeadlockRecovery: Boolean = true,
    private val allowDestructiveAutoReset: Boolean = true,
    private val treatAnyRenderedFrameAsAlive: Boolean = false
) {
    companion object {
        const val DEFAULT_FREEZE_THRESHOLD_MS = 3_000L
        const val DEFAULT_MIN_AUDIO_PROGRESS_MS = 2_000L
        const val DEFAULT_STALL_WARNING_MS = 1_200L
        const val DEFAULT_START_OR_SEEK_GRACE_MS = 3_500L
        const val DEFAULT_RECOVERY_COOLDOWN_MS = 4_500L
        const val DEFAULT_HARDWARE_RETRIES_BEFORE_SW = 2
        const val DEFAULT_MAX_AUTO_RECOVERIES_PER_MEDIA = 4
        const val DEFAULT_MAX_LIFETIME_AUTO_RECOVERIES = 16
        const val STABLE_PLAYBACK_RESET_WINDOW_MS = 90_000L
        const val BUFFERED_DEADLOCK_MIN_BUFFER_MS = 5_000L
        const val BUFFERED_DEADLOCK_THRESHOLD_MS = 6_000L
        const val MIN_HEALTHY_BASE_FPS = 2.0f
        const val TV_FREEZE_THRESHOLD_MS = 8_000L
        const val TV_MIN_AUDIO_PROGRESS_MS = 6_000L
        const val TV_START_OR_SEEK_GRACE_MS = 10_000L
        const val TV_RECOVERY_COOLDOWN_MS = 15_000L
        const val TV_MAX_AUTO_RECOVERIES_PER_MEDIA = 1
        private const val FPS_WINDOW_MS = 3_000L
        private const val MAX_EXPECTED_CONTINUOUS_JUMP_MS = 4_500L

        /**
         * Creates a device-appropriate watchdog profile:
         * - On Android TV & API <= 29 OMX devices (`isTvOrStationarySurface == true`, e.g. Amlogic
         *   `OMX.amlogic.avc.decoder.awesome`), disables `STATE_BUFFERING` deadlock kills and
         *   forbids automatic destructive `player.stop()` / `disconnectFromSurface` restarts so
         *   healthy streams never enter an ~8-second audio-focus + OMX recreation loop.
         * - On modern Android 11+ phones/tablets, keeps full 3-tier recovery enabled.
         */
        fun forDevice(isTvOrStationarySurface: Boolean): VideoFreezeWatchdog {
            return if (isTvOrStationarySurface) {
                VideoFreezeWatchdog(
                    freezeThresholdMs = TV_FREEZE_THRESHOLD_MS,
                    minAudioProgressMs = TV_MIN_AUDIO_PROGRESS_MS,
                    stallWarningMs = 3_000L,
                    startOrSeekGraceMs = TV_START_OR_SEEK_GRACE_MS,
                    recoveryCooldownMs = TV_RECOVERY_COOLDOWN_MS,
                    hardwareRetriesBeforeSw = 1,
                    maxAutoRecoveriesPerMedia = TV_MAX_AUTO_RECOVERIES_PER_MEDIA,
                    allowBufferedDeadlockRecovery = false,
                    allowDestructiveAutoReset = false,
                    treatAnyRenderedFrameAsAlive = true
                )
            } else {
                VideoFreezeWatchdog()
            }
        }

        /**
         * Computes a safe forward-nudged resume timestamp for video freeze recovery so the decoder
         * lands on the NEXT IDR keyframe instead of snapping backwards into the exact same corrupt
         * GOP / B-frame sequence that just caused the freeze.
         */
        fun computeRecoveryResumePositionMs(
            currentPositionMs: Long,
            durationMs: Long,
            isLiveStream: Boolean,
            forwardNudgeMs: Long
        ): Long {
            val safeCurrent = currentPositionMs.coerceAtLeast(0L)
            if (isLiveStream || forwardNudgeMs <= 0L) return safeCurrent
            val nudged = safeCurrent + forwardNudgeMs
            return if (durationMs > 2_000L) {
                val maxSafePos = (durationMs - 1_500L).coerceAtLeast(safeCurrent)
                nudged.coerceAtMost(maxSafePos)
            } else {
                nudged
            }
        }

        fun formatStatusSummary(
            status: VideoFreezeStatus,
            renderedFps: Float,
            stalledDurationMs: Long,
            totalRecoveries: Int
        ): String {
            val fpsPart = if (renderedFps >= 0.5f) {
                "${renderedFps.roundToInt()} fps"
            } else {
                ""
            }
            return when (status) {
                VideoFreezeStatus.STALLING -> {
                    val stalledSec = (stalledDurationMs.coerceAtLeast(0L) / 1000.0)
                    String.format(Locale.US, "Frozen %.1fs", stalledSec)
                }
                VideoFreezeStatus.RECOVERING -> {
                    if (totalRecoveries > 0) "Recovering (×$totalRecoveries)…" else "Recovering…"
                }
                VideoFreezeStatus.EXHAUSTED -> {
                    if (totalRecoveries > 0) "Stalled · Reset ×$totalRecoveries (Manual)" else "Stalled (Manual Reset)"
                }
                VideoFreezeStatus.HEALTHY -> {
                    buildString {
                        if (totalRecoveries > 0) {
                            append("Recovered ×$totalRecoveries")
                        } else {
                            append("OK")
                        }
                        if (fpsPart.isNotEmpty()) {
                            append(" · ")
                            append(fpsPart)
                        }
                    }
                }
            }
        }
    }

    private val lock = Any()
    private var hasInitializedBaseline: Boolean = false
    private var hasSeenDecoderCounterProgress: Boolean = false
    private var lastDecoderRenderedCount: Long = 0L
    private var lastCallbackFrameCount: Long = 0L
    private var lastDroppedFrameCount: Long = 0L
    private var lastPlaybackPosMs: Long = 0L
    private var lastSampleElapsedMs: Long = 0L

    private var stallStartElapsedMs: Long = 0L
    private var stallStartPlaybackPosMs: Long = 0L
    private var bufferedDeadlockStartElapsedMs: Long = 0L
    private var graceUntilElapsedMs: Long = 0L
    private var lastRecoveryElapsedMs: Long = 0L
    private var lastHealthyFrameElapsedMs: Long = 0L
    private var continuousHealthySinceMs: Long = 0L

    private var hardwareRecoveryAttempts: Int = 0
    private var consecutiveAutoRecoveries: Int = 0
    private var totalAutoRecoveries: Int = 0
    private var manualRecoveries: Int = 0
    private var lastStatus: VideoFreezeStatus = VideoFreezeStatus.HEALTHY

    private val fpsSamples = ArrayDeque<Pair<Long, Long>>()

    fun resetForNewMedia(nowElapsedMs: Long) {
        synchronized(lock) {
            hasInitializedBaseline = false
            hasSeenDecoderCounterProgress = false
            lastDecoderRenderedCount = 0L
            lastCallbackFrameCount = 0L
            lastDroppedFrameCount = 0L
            lastPlaybackPosMs = 0L
            lastSampleElapsedMs = nowElapsedMs
            stallStartElapsedMs = 0L
            stallStartPlaybackPosMs = 0L
            bufferedDeadlockStartElapsedMs = 0L
            graceUntilElapsedMs = nowElapsedMs + startOrSeekGraceMs
            lastRecoveryElapsedMs = 0L
            lastHealthyFrameElapsedMs = 0L
            continuousHealthySinceMs = 0L
            hardwareRecoveryAttempts = 0
            consecutiveAutoRecoveries = 0
            totalAutoRecoveries = 0
            manualRecoveries = 0
            lastStatus = VideoFreezeStatus.HEALTHY
            fpsSamples.clear()
        }
    }

    fun markSeekOrTransition(
        nowElapsedMs: Long,
        graceMs: Long = startOrSeekGraceMs,
        resetConsecutiveBudget: Boolean = false
    ) {
        synchronized(lock) {
            stallStartElapsedMs = 0L
            stallStartPlaybackPosMs = 0L
            bufferedDeadlockStartElapsedMs = 0L
            graceUntilElapsedMs = maxOf(graceUntilElapsedMs, nowElapsedMs + graceMs)
            if (resetConsecutiveBudget) {
                consecutiveAutoRecoveries = 0
                if (lastStatus == VideoFreezeStatus.EXHAUSTED) {
                    lastStatus = VideoFreezeStatus.HEALTHY
                }
            }
            if (lastStatus == VideoFreezeStatus.STALLING) {
                lastStatus = VideoFreezeStatus.HEALTHY
            }
        }
    }

    fun markManualRecovery(nowElapsedMs: Long) {
        synchronized(lock) {
            manualRecoveries++
            consecutiveAutoRecoveries = 0
            stallStartElapsedMs = 0L
            stallStartPlaybackPosMs = 0L
            bufferedDeadlockStartElapsedMs = 0L
            graceUntilElapsedMs = nowElapsedMs + startOrSeekGraceMs
            lastRecoveryElapsedMs = nowElapsedMs
            lastStatus = VideoFreezeStatus.RECOVERING
            fpsSamples.clear()
            hasInitializedBaseline = false
            hasSeenDecoderCounterProgress = false
        }
    }

    fun evaluate(
        nowElapsedMs: Long,
        isPlaying: Boolean,
        isPlaybackReady: Boolean,
        hasActiveVideoTrack: Boolean,
        isBackgroundAudioActive: Boolean,
        playbackPositionMs: Long,
        playbackSpeed: Float,
        decoderRenderedCount: Long,
        callbackFrameCount: Long,
        isSoftwareDecoder: Boolean,
        canFallbackToSoftware: Boolean,
        droppedFrameCount: Long = 0L,
        playWhenReady: Boolean = false,
        isBuffering: Boolean = false,
        bufferAheadMs: Long = 0L
    ): VideoFreezeEvaluation {
        synchronized(lock) {
            val safeDecoderCount = decoderRenderedCount.coerceAtLeast(0L)
            val safeCallbackCount = callbackFrameCount.coerceAtLeast(0L)
            val safeDroppedCount = droppedFrameCount.coerceAtLeast(0L)
            val safePosMs = playbackPositionMs.coerceAtLeast(0L)

            if (!hasInitializedBaseline) {
                hasInitializedBaseline = true
                lastDecoderRenderedCount = safeDecoderCount
                lastCallbackFrameCount = safeCallbackCount
                lastDroppedFrameCount = safeDroppedCount
                lastPlaybackPosMs = safePosMs
                lastSampleElapsedMs = nowElapsedMs
                return VideoFreezeEvaluation(
                    action = VideoFreezeRecoveryAction.NONE,
                    snapshot = buildSnapshotLocked(nowElapsedMs, stalledDurationMs = 0L)
                )
            }

            // Compute monotonic frame deltas (safely handling decoder counter resets back to 0)
            val decoderDelta = if (safeDecoderCount >= lastDecoderRenderedCount) {
                safeDecoderCount - lastDecoderRenderedCount
            } else {
                safeDecoderCount
            }
            val callbackDelta = if (safeCallbackCount >= lastCallbackFrameCount) {
                safeCallbackCount - lastCallbackFrameCount
            } else {
                safeCallbackCount
            }
            val droppedDelta = if (safeDroppedCount >= lastDroppedFrameCount) {
                safeDroppedCount - lastDroppedFrameCount
            } else {
                safeDroppedCount
            }

            if (decoderDelta > 0L) {
                hasSeenDecoderCounterProgress = true
            }

            // VideoFrameMetadataListener fires BEFORE MediaCodec releases to Surface; if MediaCodec
            // counters were previously advancing but now render 0 frames while dropping >= 4 frames
            // in the same tick, do NOT let callback frames hide a deadlocked Surface/decoder.
            val callbackMaskedByDrops = hasSeenDecoderCounterProgress &&
                decoderDelta == 0L &&
                droppedDelta >= 4L
            val effectiveFrames = if (callbackMaskedByDrops) {
                0L
            } else {
                maxOf(decoderDelta, callbackDelta)
            }

            val posDelta = safePosMs - lastPlaybackPosMs
            lastDecoderRenderedCount = safeDecoderCount
            lastCallbackFrameCount = safeCallbackCount
            lastDroppedFrameCount = safeDroppedCount
            lastPlaybackPosMs = safePosMs
            // A frame delta covers the interval starting at the previous tick. Using the end
            // timestamp overstates FPS by one tick (e.g. ~29 fps for a 24 fps source).
            if (effectiveFrames > 0L) {
                fpsSamples.addLast(lastSampleElapsedMs to effectiveFrames)
            }
            lastSampleElapsedMs = nowElapsedMs
            pruneFpsLocked(nowElapsedMs)

            val rollingFps = computeRenderedFpsLocked(nowElapsedMs)
            val minHealthyFps = (MIN_HEALTHY_BASE_FPS * playbackSpeed.coerceIn(0.25f, 2.0f))
                .coerceAtLeast(1.0f)
            val isDropChoked = !treatAnyRenderedFrameAsAlive &&
                droppedDelta >= 6L &&
                effectiveFrames * 4L <= droppedDelta
            val isHealthyFrameProgress = if (treatAnyRenderedFrameAsAlive) {
                effectiveFrames > 0L
            } else {
                effectiveFrames > 0L && !isDropChoked && (
                    effectiveFrames >= 2L ||
                        (rollingFps >= minHealthyFps && droppedDelta < 4L)
                    )
            }

            if (isHealthyFrameProgress) {
                lastHealthyFrameElapsedMs = nowElapsedMs
                if (continuousHealthySinceMs == 0L) {
                    continuousHealthySinceMs = nowElapsedMs
                }
                stallStartElapsedMs = 0L
                stallStartPlaybackPosMs = 0L
                bufferedDeadlockStartElapsedMs = 0L
                lastStatus = VideoFreezeStatus.HEALTHY

                // Forgive transient HW glitches and consecutive recovery budget after 90s healthy playback
                if ((hardwareRecoveryAttempts > 0 || consecutiveAutoRecoveries > 0) &&
                    lastRecoveryElapsedMs > 0L &&
                    nowElapsedMs - lastRecoveryElapsedMs >= stablePlaybackResetWindowMs &&
                    nowElapsedMs - continuousHealthySinceMs >= stablePlaybackResetWindowMs
                ) {
                    hardwareRecoveryAttempts = 0
                    consecutiveAutoRecoveries = 0
                }
                return VideoFreezeEvaluation(
                    action = VideoFreezeRecoveryAction.NONE,
                    snapshot = buildSnapshotLocked(nowElapsedMs, stalledDurationMs = 0L)
                )
            }

            // Guard 0: Buffered video-decoder deadlock detector —
            // If ExoPlayer is stuck in STATE_BUFFERING with playWhenReady=true and >= 5s of data
            // ALREADY buffered in RAM (proving network is NOT starved), yet 0 healthy video frames
            // render for >= 6s, MediaCodecVideoRenderer is deadlocked waiting for a first/next frame.
            if (allowBufferedDeadlockRecovery &&
                !isPlaybackReady &&
                isBuffering &&
                playWhenReady &&
                hasActiveVideoTrack &&
                !isBackgroundAudioActive &&
                bufferAheadMs >= BUFFERED_DEADLOCK_MIN_BUFFER_MS &&
                nowElapsedMs >= graceUntilElapsedMs
            ) {
                stallStartElapsedMs = 0L
                stallStartPlaybackPosMs = 0L
                continuousHealthySinceMs = 0L
                if (bufferedDeadlockStartElapsedMs == 0L) {
                    bufferedDeadlockStartElapsedMs = nowElapsedMs
                    return VideoFreezeEvaluation(
                        action = VideoFreezeRecoveryAction.NONE,
                        snapshot = buildSnapshotLocked(nowElapsedMs, stalledDurationMs = 0L)
                    )
                }
                val deadlockMs = (nowElapsedMs - bufferedDeadlockStartElapsedMs).coerceAtLeast(0L)
                if (deadlockMs >= stallWarningMs) {
                    lastStatus = if (isAutoRecoveryBudgetExhaustedLocked()) {
                        VideoFreezeStatus.EXHAUSTED
                    } else {
                        VideoFreezeStatus.STALLING
                    }
                }
                if (deadlockMs >= BUFFERED_DEADLOCK_THRESHOLD_MS) {
                    return triggerRecoveryOrHoldLocked(
                        nowElapsedMs = nowElapsedMs,
                        wallStallMs = deadlockMs,
                        isSoftwareDecoder = isSoftwareDecoder,
                        canFallbackToSoftware = canFallbackToSoftware
                    )
                }
                return VideoFreezeEvaluation(
                    action = VideoFreezeRecoveryAction.NONE,
                    snapshot = buildSnapshotLocked(nowElapsedMs, stalledDurationMs = deadlockMs)
                )
            } else {
                bufferedDeadlockStartElapsedMs = 0L
            }

            // Guard 1: Non-playing, buffering (without full buffer), audio-only, background audio, or 0x speed never freeze-trigger
            if (!isPlaying || !isPlaybackReady || !hasActiveVideoTrack || isBackgroundAudioActive || playbackSpeed <= 0f) {
                stallStartElapsedMs = 0L
                stallStartPlaybackPosMs = 0L
                continuousHealthySinceMs = 0L
                if (lastStatus == VideoFreezeStatus.STALLING) {
                    lastStatus = VideoFreezeStatus.HEALTHY
                }
                return VideoFreezeEvaluation(
                    action = VideoFreezeRecoveryAction.NONE,
                    snapshot = buildSnapshotLocked(nowElapsedMs, stalledDurationMs = 0L)
                )
            }

            // Guard 2: Unannounced large timeline jump (seek/chapter/discontinuity) resets stall window
            val maxExpectedStep = (MAX_EXPECTED_CONTINUOUS_JUMP_MS * playbackSpeed.coerceIn(0.5f, 4f)).toLong()
            if (posDelta < 0L || posDelta > maxExpectedStep) {
                stallStartElapsedMs = 0L
                stallStartPlaybackPosMs = 0L
                graceUntilElapsedMs = maxOf(graceUntilElapsedMs, nowElapsedMs + 1_500L)
                return VideoFreezeEvaluation(
                    action = VideoFreezeRecoveryAction.NONE,
                    snapshot = buildSnapshotLocked(nowElapsedMs, stalledDurationMs = 0L)
                )
            }

            // Guard 3: Startup, seek, or post-recovery grace period
            if (nowElapsedMs < graceUntilElapsedMs) {
                stallStartElapsedMs = 0L
                stallStartPlaybackPosMs = 0L
                return VideoFreezeEvaluation(
                    action = VideoFreezeRecoveryAction.NONE,
                    snapshot = buildSnapshotLocked(nowElapsedMs, stalledDurationMs = 0L)
                )
            }

            // Active playback with 0 healthy video frames (either full freeze, 0.5 fps stray-frame
            // slideshow, or drop-choked decoder): track audio clock progress vs wall stall time.
            if (stallStartElapsedMs == 0L) {
                // Anchor only once audio clock actually moves forward while frames stay frozen/choked
                if (posDelta > 0L) {
                    stallStartElapsedMs = nowElapsedMs
                    stallStartPlaybackPosMs = (safePosMs - posDelta).coerceAtLeast(0L)
                    continuousHealthySinceMs = 0L
                }
                return VideoFreezeEvaluation(
                    action = VideoFreezeRecoveryAction.NONE,
                    snapshot = buildSnapshotLocked(nowElapsedMs, stalledDurationMs = 0L)
                )
            }

            val wallStallMs = (nowElapsedMs - stallStartElapsedMs).coerceAtLeast(0L)
            val audioAdvanceMs = (safePosMs - stallStartPlaybackPosMs).coerceAtLeast(0L)
            val requiredAudioAdvanceMs = (minAudioProgressMs * playbackSpeed.coerceIn(0.25f, 2.0f))
                .toLong()
                .coerceAtLeast(600L)

            if (wallStallMs >= stallWarningMs && audioAdvanceMs >= 500L) {
                lastStatus = if (isAutoRecoveryBudgetExhaustedLocked()) {
                    VideoFreezeStatus.EXHAUSTED
                } else {
                    VideoFreezeStatus.STALLING
                }
            }

            if (wallStallMs >= freezeThresholdMs && audioAdvanceMs >= requiredAudioAdvanceMs) {
                return triggerRecoveryOrHoldLocked(
                    nowElapsedMs = nowElapsedMs,
                    wallStallMs = wallStallMs,
                    isSoftwareDecoder = isSoftwareDecoder,
                    canFallbackToSoftware = canFallbackToSoftware
                )
            }

            return VideoFreezeEvaluation(
                action = VideoFreezeRecoveryAction.NONE,
                snapshot = buildSnapshotLocked(nowElapsedMs, stalledDurationMs = wallStallMs)
            )
        }
    }

    private fun isAutoRecoveryBudgetExhaustedLocked(): Boolean {
        return consecutiveAutoRecoveries >= maxAutoRecoveriesPerMedia ||
            totalAutoRecoveries >= DEFAULT_MAX_LIFETIME_AUTO_RECOVERIES
    }

    private fun triggerRecoveryOrHoldLocked(
        nowElapsedMs: Long,
        wallStallMs: Long,
        isSoftwareDecoder: Boolean,
        canFallbackToSoftware: Boolean
    ): VideoFreezeEvaluation {
        if (isAutoRecoveryBudgetExhaustedLocked()) {
            lastStatus = VideoFreezeStatus.EXHAUSTED
            return VideoFreezeEvaluation(
                action = VideoFreezeRecoveryAction.NONE,
                snapshot = buildSnapshotLocked(nowElapsedMs, stalledDurationMs = wallStallMs)
            )
        }

        if (lastRecoveryElapsedMs > 0L && nowElapsedMs - lastRecoveryElapsedMs < recoveryCooldownMs) {
            return VideoFreezeEvaluation(
                action = VideoFreezeRecoveryAction.NONE,
                snapshot = buildSnapshotLocked(nowElapsedMs, stalledDurationMs = wallStallMs)
            )
        }

        val action = when {
            !allowDestructiveAutoReset -> {
                hardwareRecoveryAttempts++
                VideoFreezeRecoveryAction.SOFT_SURFACE_RESYNC
            }
            isSoftwareDecoder -> VideoFreezeRecoveryAction.SOFTWARE_HARD_RESET
            hardwareRecoveryAttempts == 0 -> {
                hardwareRecoveryAttempts++
                VideoFreezeRecoveryAction.SOFT_SURFACE_RESYNC
            }
            hardwareRecoveryAttempts < hardwareRetriesBeforeSw -> {
                hardwareRecoveryAttempts++
                VideoFreezeRecoveryAction.HARD_HARDWARE_RESET
            }
            canFallbackToSoftware -> {
                hardwareRecoveryAttempts++
                VideoFreezeRecoveryAction.FALLBACK_TO_SOFTWARE
            }
            else -> {
                hardwareRecoveryAttempts++
                VideoFreezeRecoveryAction.HARD_HARDWARE_RESET
            }
        }

        consecutiveAutoRecoveries++
        totalAutoRecoveries++
        lastRecoveryElapsedMs = nowElapsedMs
        graceUntilElapsedMs = nowElapsedMs + startOrSeekGraceMs
        stallStartElapsedMs = 0L
        stallStartPlaybackPosMs = 0L
        bufferedDeadlockStartElapsedMs = 0L
        continuousHealthySinceMs = 0L
        lastStatus = VideoFreezeStatus.RECOVERING
        fpsSamples.clear()
        hasInitializedBaseline = false
        hasSeenDecoderCounterProgress = false

        return VideoFreezeEvaluation(
            action = action,
            snapshot = buildSnapshotLocked(nowElapsedMs, stalledDurationMs = wallStallMs)
        )
    }

    fun snapshot(nowElapsedMs: Long): VideoFreezeSnapshot {
        synchronized(lock) {
            pruneFpsLocked(nowElapsedMs)
            val stalledMs = when {
                stallStartElapsedMs > 0L -> (nowElapsedMs - stallStartElapsedMs).coerceAtLeast(0L)
                bufferedDeadlockStartElapsedMs > 0L -> (nowElapsedMs - bufferedDeadlockStartElapsedMs).coerceAtLeast(0L)
                else -> 0L
            }
            return buildSnapshotLocked(nowElapsedMs, stalledDurationMs = stalledMs)
        }
    }

    private fun pruneFpsLocked(nowElapsedMs: Long) {
        val cutoff = nowElapsedMs - FPS_WINDOW_MS
        while (fpsSamples.isNotEmpty() && fpsSamples.first().first < cutoff) {
            fpsSamples.removeFirst()
        }
    }

    private fun computeRenderedFpsLocked(nowElapsedMs: Long): Float {
        if (fpsSamples.isEmpty()) return 0f
        val totalFrames = fpsSamples.sumOf { it.second }
        if (totalFrames <= 0L) return 0f
        val spanMs = (nowElapsedMs - fpsSamples.first().first).coerceIn(500L, FPS_WINDOW_MS)
        return totalFrames.toFloat() / (spanMs.toFloat() / 1_000f)
    }

    private fun buildSnapshotLocked(nowElapsedMs: Long, stalledDurationMs: Long): VideoFreezeSnapshot {
        val fps = computeRenderedFpsLocked(nowElapsedMs)
        val totalRecoveries = totalAutoRecoveries + manualRecoveries
        return VideoFreezeSnapshot(
            status = lastStatus,
            renderedFps = fps,
            stalledDurationMs = stalledDurationMs,
            hardwareRecoveryAttempts = hardwareRecoveryAttempts,
            totalAutoRecoveries = totalAutoRecoveries,
            manualRecoveries = manualRecoveries,
            isFreezeDetected = lastStatus == VideoFreezeStatus.STALLING ||
                lastStatus == VideoFreezeStatus.RECOVERING ||
                lastStatus == VideoFreezeStatus.EXHAUSTED,
            statusSummary = formatStatusSummary(
                status = lastStatus,
                renderedFps = fps,
                stalledDurationMs = stalledDurationMs,
                totalRecoveries = totalRecoveries
            )
        )
    }
}
