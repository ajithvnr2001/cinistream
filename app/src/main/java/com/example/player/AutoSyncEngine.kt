package com.example.player

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sqrt

enum class AudioOutputRoute(
    val label: String,
    val typicalLatencyMs: Long
) {
    SPEAKER("Device Speaker", 0L),
    WIRED("Wired / Aux", 0L),
    HDMI("HDMI / TV Audio", 0L),
    BLUETOOTH_A2DP("Bluetooth A2DP", 200L),
    BLUETOOTH_LE("Bluetooth LE Audio", 60L),
    USB("USB Audio", 0L)
}

enum class AutoSyncStatus(val label: String) {
    DISABLED("Off"),
    IDLE("Ready"),
    LISTENING("Listening to dialogue"),
    IN_SYNC("In Sync"),
    DRIFT_DETECTED("Sync Drift Detected"),
    CONTAINER_WARNING("Track Mismatch Detected")
}

data class SpeechSubtitleCorrelationResult(
    val detectedLagMs: Long = 0L, // Positive => subtitles are LATE vs speech; Negative => subtitles are EARLY vs speech
    val confidencePercent: Int = 0,
    val correlationR: Float = 0f,
    val peakToSidelobeRatio: Float = 0f,
    val cueCount: Int = 0,
    val analyzedSeconds: Int = 0,
    val isReliable: Boolean = false
)

data class AutoSyncSnapshot(
    val status: AutoSyncStatus = AutoSyncStatus.IDLE,
    val isPcmSpeechScanActive: Boolean = false,
    val collectedDialogueSeconds: Int = 0,
    val requiredDialogueSeconds: Int = AutoSyncEngine.MIN_ANALYZE_SECONDS,
    val collectedSubtitleCues: Int = 0,
    val speechSubtitleResult: SpeechSubtitleCorrelationResult? = null,
    val mkvAudit: MkvSyncAuditResult = MkvSyncAuditResult(),
    val containerInitialPtsSkewMs: Long = 0L,
    val liveAvClockSkewMs: Long = 0L,
    val audioOutputRoute: AudioOutputRoute = AudioOutputRoute.SPEAKER,
    val suggestedSubtitleShiftMs: Long? = null,
    val suggestedAudioDelayMs: Long? = null,
    val progressiveFpsDriftActive: Boolean = false,
    val headline: String = "Tap Scan or play dialogue with subtitles to detect sync",
    val detail: String = "",
    val hasActionableSuggestion: Boolean = false,
    val lastUpdatedMs: Long = 0L
) {
    companion object {
        fun disabled(): AutoSyncSnapshot = AutoSyncSnapshot(
            status = AutoSyncStatus.DISABLED,
            headline = "Auto-Sync Detector is turned off",
            detail = "Enable anytime to inspect MKV track drift & speech-to-subtitle timing",
            hasActionableSuggestion = false
        )
    }
}

/**
 * Strict, deterministic gating policy for the non-blocking floating Auto-Sync banner in PlayerScreen.
 *
 * Prevents false-positive popups on properly synced videos and produces a **stable category key**
 * (never embedding fluctuating confidence% or millisecond jitter) so auto-dismiss timers never reset
 * and dismissed banners stay gone for the remainder of the video.
 */
object AutoSyncAlertPolicy {
    const val AUTO_DISMISS_MS = 6_000L
    const val BANNER_MIN_DRIFT_MS = 500L
    const val BANNER_MIN_CONFIDENCE = 80
    const val BANNER_MIN_CORRELATION_R = 0.35f
    const val BANNER_MIN_CUES = 6
    const val BANNER_MIN_MKV_DELTA_MS = 5_000L

    fun computeBannerKey(
        snapshot: AutoSyncSnapshot,
        autoSyncEnabled: Boolean
    ): String? {
        if (!autoSyncEnabled) return null
        return when (snapshot.status) {
            AutoSyncStatus.DRIFT_DETECTED -> {
                val res = snapshot.speechSubtitleResult ?: return null
                val qualifies = res.isReliable &&
                    abs(res.detectedLagMs) >= BANNER_MIN_DRIFT_MS &&
                    res.confidencePercent >= BANNER_MIN_CONFIDENCE &&
                    res.correlationR >= BANNER_MIN_CORRELATION_R &&
                    res.cueCount >= BANNER_MIN_CUES
                if (qualifies) "DRIFT_DETECTED" else null
            }
            AutoSyncStatus.CONTAINER_WARNING -> {
                val audit = snapshot.mkvAudit
                val qualifies = audit.hasSyncWarning && (
                    audit.fpsDriftKind != FpsDriftKind.NONE ||
                        abs(audit.maxAudioVideoDurationDeltaMs) >= BANNER_MIN_MKV_DELTA_MS
                    )
                if (qualifies) "CONTAINER_WARNING" else null
            }
            AutoSyncStatus.DISABLED,
            AutoSyncStatus.IDLE,
            AutoSyncStatus.LISTENING,
            AutoSyncStatus.IN_SYNC -> null
        }
    }
}

/**
 * Pure-Kotlin real-time Audio / Lip-Sync / Subtitle Auto-Sync Detection Engine.
 *
 * Combines three real, deterministic on-device signals (zero cloud/AI mocks, <32 KB RAM):
 * 1. **Instant MKV Container Audit** ([MkvSyncInspector]): detects track duration divergence
 *    (e.g. Video 1:53:45 at 24.00 fps vs Hindi 1:53:57 / English 1:53:51) & 24.000↔23.976 FPS drift.
 * 2. **Live Speech-to-Subtitle Cross-Correlation**: matches 50 ms pre-emphasized speech VAD energy
 *    from [SpeechVadAudioProcessor] against active subtitle cues (both embedded MKV/VobSub/PGS/SRT
 *    and external `.srt`/`.vtt`/`.ass`) across `±15,000 ms` using Pearson correlation + Peak-to-Sidelobe Ratio.
 * 3. **Pipeline & Output Route Telemetry**: tracks initial container Audio/Video PTS delta,
 *    live rendered VideoFrameMetadata vs Audio clock skew, and Bluetooth A2DP output latency.
 */
class AutoSyncEngine {

    companion object {
        const val BIN_MS = 50L
        const val WINDOW_SECONDS = 90
        const val RING_CAPACITY = (WINDOW_SECONDS * 1000 / BIN_MS).toInt() // 1,800 bins (~21 KB)
        const val MIN_ANALYZE_SECONDS = 16
        const val MIN_SUBTITLE_CUES = 4
        const val MAX_LAG_MS = 15_000L
        const val MAX_LAG_BINS = (MAX_LAG_MS / BIN_MS).toInt() // 300 bins = ±15 s
        const val MIN_ACTIONABLE_OFFSET_MS = 300L
        const val RELIABLE_CONFIDENCE_THRESHOLD = 55
        const val HIGH_CONFIDENCE_THRESHOLD = 72
        private const val SUBTITLE_MAX_HOLD_MS = 5_500L

        /**
         * Pure DSP cross-correlation solver mapping 50 ms speech energy bins against 50 ms subtitle
         * activity bins over lags `[-MAX_LAG_BINS, +MAX_LAG_BINS]` (±15 s).
         *
         * Convention for returned `detectedLagMs`:
         * - **Positive (+L ms)**: Subtitle cue appears `L ms` LATE after speech.
         *   -> To fix subtitles: shift subtitle offset by `-L ms` (earlier).
         *   -> To fix dubbed/shifted audio (when subtitles match video): shift audio delay by `+L ms` (later).
         * - **Negative (-L ms)**: Subtitle cue appears `L ms` EARLY before speech.
         *   -> To fix subtitles: shift subtitle offset by `+L ms` (later).
         *   -> To fix shifted audio: shift audio delay by `-L ms` (earlier).
         */
        fun computeSpeechToSubtitleCorrelation(
            speechEnergyBins: FloatArray,
            subtitleActivityBins: FloatArray,
            cueTransitions: Int,
            binMs: Long = BIN_MS,
            maxLagBins: Int = MAX_LAG_BINS
        ): SpeechSubtitleCorrelationResult {
            val n = min(speechEnergyBins.size, subtitleActivityBins.size)
            val analyzedSec = ((n * binMs) / 1000L).toInt()
            if (n < (MIN_ANALYZE_SECONDS * 1000L / binMs).toInt() || cueTransitions < MIN_SUBTITLE_CUES) {
                return SpeechSubtitleCorrelationResult(
                    cueCount = cueTransitions,
                    analyzedSeconds = analyzedSec,
                    isReliable = false
                )
            }

            // 1. Adaptive noise-floor Speech VAD (energy > 42nd percentile + floor margin) + 150ms hangover
            val sorted = speechEnergyBins.copyOf(n).also { it.sort() }
            val p40 = sorted[(n * 0.40).toInt().coerceIn(0, n - 1)]
            val p90 = sorted[(n * 0.90).toInt().coerceIn(0, n - 1)]
            val dynamicRange = p90 - p40
            if (dynamicRange < 1e-4f) {
                // Essentially silent audio track
                return SpeechSubtitleCorrelationResult(
                    cueCount = cueTransitions,
                    analyzedSeconds = analyzedSec,
                    isReliable = false
                )
            }
            val threshold = p40 + dynamicRange * 0.22f
            val vad = FloatArray(n)
            var hangover = 0
            for (i in 0 until n) {
                if (speechEnergyBins[i] > threshold) {
                    vad[i] = 1f
                    hangover = 3 // 150 ms hangover bridges short syllable pauses
                } else if (hangover > 0) {
                    vad[i] = 0.65f
                    hangover--
                } else {
                    vad[i] = 0f
                }
            }

            // Verify subtitle track actually varies (not permanently on or off)
            var subSum = 0.0
            var vadSum = 0.0
            for (i in 0 until n) {
                subSum += subtitleActivityBins[i]
                vadSum += vad[i]
            }
            val subMean = (subSum / n.toDouble()).toFloat()
            val vadMean = (vadSum / n.toDouble()).toFloat()
            if (subMean < 0.03f || subMean > 0.96f || vadMean < 0.03f || vadMean > 0.97f) {
                return SpeechSubtitleCorrelationResult(
                    cueCount = cueTransitions,
                    analyzedSeconds = analyzedSec,
                    isReliable = false
                )
            }

            val vCentered = FloatArray(n) { vad[it] - vadMean }
            val sCentered = FloatArray(n) { subtitleActivityBins[it] - subMean }

            // 2. Normalized cross-correlation sweep over [-effectiveMaxLag, +effectiveMaxLag]
            val effectiveMaxLag = min(maxLagBins, (n * 45) / 100)
            val minOverlap = max(120, n / 3)
            val lagCount = effectiveMaxLag * 2 + 1
            val corrValues = FloatArray(lagCount)
            var bestLag = 0
            var bestR = -2f

            for (idx in 0 until lagCount) {
                val lag = idx - effectiveMaxLag
                val s0: Int
                val s1: Int
                val len: Int
                if (lag >= 0) {
                    s0 = 0
                    s1 = lag
                    len = n - lag
                } else {
                    s0 = -lag
                    s1 = 0
                    len = n + lag
                }
                if (len < minOverlap) {
                    corrValues[idx] = 0f
                    continue
                }
                var num = 0.0
                var da = 0.0
                var db = 0.0
                var k = 0
                while (k < len) {
                    val va = vCentered[s0 + k].toDouble()
                    val vb = sCentered[s1 + k].toDouble()
                    num += va * vb
                    da += va * va
                    db += vb * vb
                    k++
                }
                val denom = sqrt(da * db)
                val r = if (denom > 1e-9) (num / denom).toFloat() else 0f
                corrValues[idx] = r
                if (r > bestR) {
                    bestR = r
                    bestLag = lag
                }
            }

            // 3. Peak-to-Sidelobe Ratio (PSR): excludes ±600ms around peak so wide speech lobes don't inflate std
            val excludeRadiusBins = (600L / binMs).toInt().coerceAtLeast(4)
            var sideSum = 0.0
            var sideSqSum = 0.0
            var sideCount = 0
            for (idx in 0 until lagCount) {
                val lag = idx - effectiveMaxLag
                if (abs(lag - bestLag) > excludeRadiusBins) {
                    val v = corrValues[idx].toDouble()
                    sideSum += v
                    sideSqSum += v * v
                    sideCount++
                }
            }
            val sideMean = if (sideCount > 0) sideSum / sideCount else 0.0
            val sideVar = if (sideCount > 1) (sideSqSum / sideCount - sideMean * sideMean).coerceAtLeast(1e-6) else 1e-4
            val psr = ((bestR.toDouble() - sideMean) / sqrt(sideVar)).toFloat().coerceAtLeast(0f)

            // 4. Confidence score (0..100%) blending Pearson r, peak sharpness (PSR), and cue count
            val rScore = ((bestR - 0.12f) / 0.48f).coerceIn(0f, 1f)
            val psrScore = ((psr - 1.8f) / 3.5f).coerceIn(0f, 1f)
            val cueScore = (cueTransitions.toFloat() / 10f).coerceIn(0.35f, 1f)
            val confidence = ((rScore * 0.50f + psrScore * 0.35f + cueScore * 0.15f) * 100f)
                .roundToInt()
                .coerceIn(0, 100)

            val isReliable = bestR >= 0.22f && psr >= 2.2f && confidence >= RELIABLE_CONFIDENCE_THRESHOLD

            return SpeechSubtitleCorrelationResult(
                detectedLagMs = bestLag * binMs,
                confidencePercent = confidence,
                correlationR = bestR,
                peakToSidelobeRatio = psr,
                cueCount = cueTransitions,
                analyzedSeconds = analyzedSec,
                isReliable = isReliable
            )
        }

        /**
         * Inspects Android's active audio output devices to detect Bluetooth A2DP / HDMI / Wired / Speaker.
         */
        fun detectAudioOutputRoute(context: Context): AudioOutputRoute {
            return runCatching {
                val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                    ?: return AudioOutputRoute.SPEAKER
                val devices = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                when {
                    devices.any { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP } ->
                        AudioOutputRoute.BLUETOOTH_A2DP
                    devices.any { it.type == 26 /* TYPE_BLE_HEADSET */ || it.type == 27 /* TYPE_BLE_SPEAKER */ } ->
                        AudioOutputRoute.BLUETOOTH_LE
                    devices.any {
                        it.type == AudioDeviceInfo.TYPE_HDMI ||
                            it.type == AudioDeviceInfo.TYPE_HDMI_ARC ||
                            it.type == 29 /* TYPE_HDMI_EARC */
                    } -> AudioOutputRoute.HDMI
                    devices.any {
                        it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                            it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET
                    } -> AudioOutputRoute.WIRED
                    devices.any {
                        it.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
                            it.type == AudioDeviceInfo.TYPE_USB_HEADSET
                    } -> AudioOutputRoute.USB
                    else -> AudioOutputRoute.SPEAKER
                }
            }.getOrDefault(AudioOutputRoute.SPEAKER)
        }
    }

    private val lock = Any()
    private val speechBins = FloatArray(RING_CAPACITY)
    private val subtitleBins = FloatArray(RING_CAPACITY)
    private val binValid = BooleanArray(RING_CAPACITY)

    private var baseBinIndex: Long = -1L
    private var maxBinOffset: Int = -1
    private var currentSubActive: Boolean = false
    private var lastSubChangePosMs: Long = 0L
    private var cueTransitionCount: Int = 0

    private var lastMkvAudit: MkvSyncAuditResult = MkvSyncAuditResult()
    private var containerFirstVideoPtsUs: Long = Long.MIN_VALUE
    private var containerFirstAudioPtsUs: Long = Long.MIN_VALUE
    private var containerFirstTextPtsUs: Long = Long.MIN_VALUE
    private var lastSpeechSubResult: SpeechSubtitleCorrelationResult? = null
    private var smoothedClockSkewMs: Float = 0f
    private var hasClockSkewSample: Boolean = false
    private var activeRoute: AudioOutputRoute = AudioOutputRoute.SPEAKER
    private var progressiveFpsDriftEnabled: Boolean = false

    fun resetForNewMedia() {
        synchronized(lock) {
            clearTimelineLocked()
            lastMkvAudit = MkvSyncAuditResult()
            containerFirstVideoPtsUs = Long.MIN_VALUE
            containerFirstAudioPtsUs = Long.MIN_VALUE
            containerFirstTextPtsUs = Long.MIN_VALUE
            lastSpeechSubResult = null
            smoothedClockSkewMs = 0f
            hasClockSkewSample = false
            progressiveFpsDriftEnabled = false
        }
    }

    /**
     * Clears the rolling dialogue timeline after a seek or manual sync change so fresh dialogue
     * is measured without mixing pre-seek and post-seek positions.
     */
    fun resetTimelineAfterSeekOrOffsetChange() {
        synchronized(lock) {
            clearTimelineLocked()
            lastSpeechSubResult = null
        }
    }

    private fun clearTimelineLocked() {
        speechBins.fill(0f)
        subtitleBins.fill(0f)
        binValid.fill(false)
        baseBinIndex = -1L
        maxBinOffset = -1
        currentSubActive = false
        lastSubChangePosMs = 0L
        cueTransitionCount = 0
    }

    fun setMkvAudit(audit: MkvSyncAuditResult) {
        synchronized(lock) {
            lastMkvAudit = audit
        }
    }

    fun setAudioOutputRoute(route: AudioOutputRoute) {
        synchronized(lock) {
            activeRoute = route
        }
    }

    fun setProgressiveFpsDriftEnabled(enabled: Boolean) {
        synchronized(lock) {
            progressiveFpsDriftEnabled = enabled
        }
    }

    fun isProgressiveFpsDriftEnabled(): Boolean = synchronized(lock) { progressiveFpsDriftEnabled }

    fun getMkvAudit(): MkvSyncAuditResult = synchronized(lock) { lastMkvAudit }

    fun recordFirstTrackPts(trackType: Int, rawPtsUs: Long) {
        if (rawPtsUs < 0L) return
        synchronized(lock) {
            when (trackType) {
                0 -> if (containerFirstVideoPtsUs == Long.MIN_VALUE) containerFirstVideoPtsUs = rawPtsUs
                1 -> if (containerFirstAudioPtsUs == Long.MIN_VALUE) containerFirstAudioPtsUs = rawPtsUs
                2 -> if (containerFirstTextPtsUs == Long.MIN_VALUE) containerFirstTextPtsUs = rawPtsUs
            }
        }
    }

    fun recordLiveAvClockSkew(videoFramePtsUs: Long, playerPositionMs: Long) {
        if (videoFramePtsUs < 0L || playerPositionMs < 0L) return
        val deltaMs = (videoFramePtsUs / 1_000L) - playerPositionMs
        // Ignore seek transients > 5s
        if (abs(deltaMs) > 5_000L) return
        synchronized(lock) {
            smoothedClockSkewMs = if (!hasClockSkewSample) {
                hasClockSkewSample = true
                deltaMs.toFloat()
            } else {
                smoothedClockSkewMs * 0.90f + deltaMs.toFloat() * 0.10f
            }
        }
    }

    fun recordSubtitleCueState(mediaPositionMs: Long, hasActiveCues: Boolean) {
        if (mediaPositionMs < 0L) return
        synchronized(lock) {
            if (hasActiveCues && !currentSubActive) {
                cueTransitionCount++
            }
            currentSubActive = hasActiveCues
            lastSubChangePosMs = mediaPositionMs
            // Stamp current bin immediately if timeline is active
            if (baseBinIndex >= 0L) {
                val bin = mediaPositionMs / BIN_MS
                val offset = (bin - baseBinIndex).toInt()
                if (offset in 0 until RING_CAPACITY) {
                    subtitleBins[offset] = if (hasActiveCues) 1f else 0f
                }
            }
        }
    }

    fun recordSpeechEnergy(mediaPositionMs: Long, energy: Float) {
        if (mediaPositionMs < 0L || !energy.isFinite()) return
        synchronized(lock) {
            val bin = mediaPositionMs / BIN_MS
            if (baseBinIndex < 0L) {
                baseBinIndex = bin
                maxBinOffset = 0
            }
            var offset = (bin - baseBinIndex).toInt()
            if (offset < 0 || offset > RING_CAPACITY + 200) {
                // Discontinuity / seek happened
                clearTimelineLocked()
                baseBinIndex = bin
                offset = 0
            } else if (offset >= RING_CAPACITY) {
                // Shift rolling window forward by 15 seconds (300 bins)
                val shift = 300
                System.arraycopy(speechBins, shift, speechBins, 0, RING_CAPACITY - shift)
                System.arraycopy(subtitleBins, shift, subtitleBins, 0, RING_CAPACITY - shift)
                System.arraycopy(binValid, shift, binValid, 0, RING_CAPACITY - shift)
                speechBins.fill(0f, RING_CAPACITY - shift, RING_CAPACITY)
                subtitleBins.fill(0f, RING_CAPACITY - shift, RING_CAPACITY)
                binValid.fill(false, RING_CAPACITY - shift, RING_CAPACITY)
                baseBinIndex += shift
                maxBinOffset = (maxBinOffset - shift).coerceAtLeast(0)
                offset = (bin - baseBinIndex).toInt().coerceIn(0, RING_CAPACITY - 1)
            }

            speechBins[offset] = energy
            // Hold subtitle cue active until cleared or max 5.5s guard against stuck cue
            val subHeld = currentSubActive && (mediaPositionMs - lastSubChangePosMs) in 0L..SUBTITLE_MAX_HOLD_MS
            subtitleBins[offset] = if (subHeld) 1f else 0f
            binValid[offset] = true
            if (offset > maxBinOffset) {
                maxBinOffset = offset
            }
        }
    }

    /**
     * Executes speech-to-subtitle correlation on the currently collected rolling window and
     * returns a fresh [AutoSyncSnapshot] combining all 3 sync layers.
     */
    fun analyzeAndSnapshot(
        isPcmObserving: Boolean,
        currentAudioDelayMs: Long,
        currentSubtitleOffsetMs: Long,
        currentPositionMs: Long,
        nowMs: Long
    ): AutoSyncSnapshot {
        val speechCopy: FloatArray
        val subCopy: FloatArray
        val cueCount: Int
        val mkvAudit: MkvSyncAuditResult
        val ptsSkewMs: Long
        val clockSkewMs: Long
        val route: AudioOutputRoute
        val fpsFixActive: Boolean

        synchronized(lock) {
            val len = (maxBinOffset + 1).coerceIn(0, RING_CAPACITY)
            speechCopy = if (len > 0) speechBins.copyOf(len) else FloatArray(0)
            subCopy = if (len > 0) subtitleBins.copyOf(len) else FloatArray(0)
            cueCount = cueTransitionCount
            mkvAudit = lastMkvAudit
            ptsSkewMs = if (containerFirstVideoPtsUs != Long.MIN_VALUE && containerFirstAudioPtsUs != Long.MIN_VALUE) {
                (containerFirstAudioPtsUs - containerFirstVideoPtsUs) / 1_000L
            } else {
                0L
            }
            clockSkewMs = if (hasClockSkewSample) smoothedClockSkewMs.roundToLong() else 0L
            route = activeRoute
            fpsFixActive = progressiveFpsDriftEnabled
        }

        val collectedSec = ((speechCopy.size * BIN_MS) / 1000L).toInt()
        val corrResult = if (speechCopy.size >= (MIN_ANALYZE_SECONDS * 1000L / BIN_MS).toInt() && cueCount >= MIN_SUBTITLE_CUES) {
            computeSpeechToSubtitleCorrelation(
                speechEnergyBins = speechCopy,
                subtitleActivityBins = subCopy,
                cueTransitions = cueCount
            ).also {
                synchronized(lock) { lastSpeechSubResult = it }
            }
        } else {
            synchronized(lock) { lastSpeechSubResult }
        }

        // Compute actionable suggestions
        var suggestedSubShiftMs: Long? = null
        var suggestedAudioDelayMs: Long? = null

        if (corrResult != null && corrResult.isReliable && abs(corrResult.detectedLagMs) >= MIN_ACTIONABLE_OFFSET_MS) {
            // Positive lag => subtitles are LATE vs speech => shift subtitles earlier (-lag) OR delay audio (+lag)
            suggestedSubShiftMs = AudioDelayMath.clampDelayMs(currentSubtitleOffsetMs - corrResult.detectedLagMs)
            suggestedAudioDelayMs = AudioDelayMath.clampDelayMs(currentAudioDelayMs + corrResult.detectedLagMs)
        } else if (mkvAudit.fpsDriftKind != FpsDriftKind.NONE && currentPositionMs > 30_000L) {
            val estDrift = mkvAudit.estimatedProgressiveDriftMsAt(currentPositionMs)
            if (abs(estDrift - currentAudioDelayMs) >= MIN_ACTIONABLE_OFFSET_MS) {
                suggestedAudioDelayMs = AudioDelayMath.clampDelayMs(estDrift)
            }
        } else if (abs(ptsSkewMs) >= 250L && currentAudioDelayMs == 0L) {
            suggestedAudioDelayMs = AudioDelayMath.clampDelayMs(-ptsSkewMs)
        }

        val status = when {
            corrResult != null && corrResult.isReliable && abs(corrResult.detectedLagMs) >= MIN_ACTIONABLE_OFFSET_MS ->
                AutoSyncStatus.DRIFT_DETECTED
            mkvAudit.hasSyncWarning ->
                AutoSyncStatus.CONTAINER_WARNING
            corrResult != null && corrResult.isReliable && abs(corrResult.detectedLagMs) < MIN_ACTIONABLE_OFFSET_MS ->
                AutoSyncStatus.IN_SYNC
            isPcmObserving && collectedSec > 0 ->
                AutoSyncStatus.LISTENING
            else ->
                AutoSyncStatus.IDLE
        }

        val headline = when (status) {
            AutoSyncStatus.DRIFT_DETECTED -> {
                val lag = corrResult!!.detectedLagMs
                val dir = if (lag > 0L) "Subtitles late" else "Subtitles early"
                "$dir by ${AudioDelayMath.formatDelayLabel(abs(lag))} (${corrResult.confidencePercent}% conf)"
            }
            AutoSyncStatus.CONTAINER_WARNING -> {
                if (mkvAudit.fpsDriftKind != FpsDriftKind.NONE) {
                    "MKV FPS/Duration Drift: ${mkvAudit.fpsDriftKind.label}"
                } else {
                    "MKV Track Duration Mismatch (${AudioDelayMath.formatDelayLabel(mkvAudit.maxAudioVideoDurationDeltaMs)})"
                }
            }
            AutoSyncStatus.IN_SYNC -> {
                "Speech & Subtitles In Sync (${AudioDelayMath.formatDelayLabel(corrResult?.detectedLagMs ?: 0L)})"
            }
            AutoSyncStatus.LISTENING -> {
                if (cueCount < MIN_SUBTITLE_CUES) {
                    "Listening (${collectedSec}s) · Enable subtitles for live speech sync"
                } else {
                    "Analyzing dialogue (${collectedSec}s / ${MIN_ANALYZE_SECONDS}s · $cueCount cues)"
                }
            }
            AutoSyncStatus.DISABLED -> "Auto-Sync Detector is turned off"
            AutoSyncStatus.IDLE -> {
                if (route == AudioOutputRoute.BLUETOOTH_A2DP) {
                    "Bluetooth A2DP active (~${route.typicalLatencyMs}ms typical lag)"
                } else {
                    "Auto-Sync ready · Play with subtitles to measure speech drift"
                }
            }
        }

        val detail = buildString {
            if (mkvAudit.summary.isNotBlank()) {
                append(mkvAudit.summary)
            }
            if (abs(ptsSkewMs) >= 150L) {
                if (isNotEmpty()) append(" · ")
                append("Start PTS delta ${AudioDelayMath.formatDelayLabel(ptsSkewMs)}")
            }
            if (route == AudioOutputRoute.BLUETOOTH_A2DP) {
                if (isNotEmpty()) append(" · ")
                append("Route: ${route.label}")
            }
            if (fpsFixActive && mkvAudit.fpsDriftKind != FpsDriftKind.NONE) {
                if (isNotEmpty()) append(" · ")
                append("24→23.976 drift tracking ON")
            }
        }

        val hasActionable = suggestedSubShiftMs != null ||
            suggestedAudioDelayMs != null ||
            mkvAudit.fpsDriftKind != FpsDriftKind.NONE ||
            (route == AudioOutputRoute.BLUETOOTH_A2DP && currentAudioDelayMs == 0L)

        return AutoSyncSnapshot(
            status = status,
            isPcmSpeechScanActive = isPcmObserving,
            collectedDialogueSeconds = collectedSec,
            requiredDialogueSeconds = MIN_ANALYZE_SECONDS,
            collectedSubtitleCues = cueCount,
            speechSubtitleResult = corrResult,
            mkvAudit = mkvAudit,
            containerInitialPtsSkewMs = ptsSkewMs,
            liveAvClockSkewMs = clockSkewMs,
            audioOutputRoute = route,
            suggestedSubtitleShiftMs = suggestedSubShiftMs,
            suggestedAudioDelayMs = suggestedAudioDelayMs,
            progressiveFpsDriftActive = fpsFixActive,
            headline = headline,
            detail = detail,
            hasActionableSuggestion = hasActionable,
            lastUpdatedMs = nowMs
        )
    }
}
